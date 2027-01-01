package com.dhananjaytech.messages.backup

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.dhananjaytech.messages.backup.appdata.AppContent
import com.dhananjaytech.messages.backup.appdata.AppDataStore
import com.dhananjaytech.messages.backup.appdata.SimData
import com.dhananjaytech.messages.backup.crypto.AndroidKeySealer
import com.dhananjaytech.messages.backup.drive.googleSignIn
import com.dhananjaytech.messages.backup.local.BackupFolder
import com.dhananjaytech.messages.backup.local.DocumentsFolder
import com.dhananjaytech.messages.backup.local.PickedFolder
import com.dhananjaytech.messages.backup.local.openSynced
import com.dhananjaytech.messages.backup.store.AndroidMessageStore
import com.dhananjaytech.messages.model.CategoryRepository
import com.dhananjaytech.messages.model.SettingsRepository
import com.dhananjaytech.messages.model.SpamRepository
import kotlinx.coroutines.CoroutineScope
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream

/** The real engine. [scope] lives as long as the app and must have a SupervisorJob. */
fun BackupEngine(
    context: Context,
    scope: CoroutineScope,
    settings: SettingsRepository,
    categories: CategoryRepository,
    spam: SpamRepository,
    appData: AppDataStore,
): BackupEngine {
    val app = context.applicationContext
    val files = File(app.noBackupFilesDir, "backup")
    val documents = AndroidDocuments(app.contentResolver)
    val google = googleSignIn(app)
    return BackupEngine(
        store = AndroidMessageStore(app),
        content = AppContent(settings, categories, spam, appData, documents::canOpen, app::sims),
        settings = settings,
        documents = documents,
        sealer = AndroidKeySealer(),
        jobs = WorkManagerJobs(app),
        scope = scope,
        files = files,
        scratch = File(app.cacheDir, "backup"),
        google = google,
        network = { app.network() },
        freeBytes = { app.filesDir.usableSpace },
        device = Build.MODEL.orEmpty(),
        appVersion = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty(),
    )
}

/** Empty without the phone permission. The number is often missing: many SIMs do not store it. */
@SuppressLint("MissingPermission", "HardwareIds")
@Suppress("DEPRECATION")
private fun Context.sims(): List<SimData> = runCatching {
    getSystemService(SubscriptionManager::class.java).activeSubscriptionInfoList.orEmpty().map { sim ->
        SimData(sim.subscriptionId, runCatching { getSystemService(TelephonyManager::class.java).createForSubscriptionId(sim.subscriptionId).line1Number }.getOrNull()?.ifBlank { null })
    }
}.getOrDefault(emptyList())

private fun Context.network(): Network {
    val manager = getSystemService(ConnectivityManager::class.java)
    val now = manager.getNetworkCapabilities(manager.activeNetwork) ?: return Network.NONE
    return when {
        !now.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> Network.NONE
        now.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) -> Network.FREE
        else -> Network.PAID
    }
}

internal class AndroidDocuments(private val resolver: ContentResolver) : Documents {
    override fun openIn(uri: String): InputStream = opened { resolver.openInputStream(Uri.parse(uri)) }
    override fun openOut(uri: String): OutputStream = opened { resolver.openSynced(Uri.parse(uri)) }
    override fun folder(uri: String): BackupFolder = when {
        uri != FIRST_FOLDER -> PickedFolder(resolver, Uri.parse(uri))
        Build.VERSION.SDK_INT >= 29 -> DocumentsFolder(resolver)
        else -> throw BackupException(BackupProblem.FOLDER_LOST)
    }
    override val firstFolder: String? = if (Build.VERSION.SDK_INT >= 29) DocumentsFolder.NAME else null

    override fun keepGrant(uri: String) {
        // The picker may have given less; what is missing shows as FOLDER_LOST when it is needed.
        for (mode in listOf(Intent.FLAG_GRANT_READ_URI_PERMISSION, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)) {
            try {
                resolver.takePersistableUriPermission(Uri.parse(uri), mode)
            } catch (_: SecurityException) {
            }
        }
    }

    override fun deleteUnfinished(uri: String) { DocumentsContract.deleteDocument(resolver, Uri.parse(uri)) }

    override fun canOpen(uri: String): Boolean = runCatching { resolver.openInputStream(Uri.parse(uri))?.use { true } }.getOrNull() ?: false

    override fun name(uri: String): String? = runCatching {
        resolver.query(Uri.parse(uri), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0)?.takeIf(String::isNotBlank) else null
        }
    }.getOrNull()

    override fun stamp(uri: String): FileStamp? = runCatching {
        resolver.query(Uri.parse(uri), arrayOf(Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0) && !it.isNull(1) && it.getLong(1) > 0) FileStamp(it.getLong(0), it.getLong(1)) else null
        }
    }.getOrNull()

    private fun <T> opened(open: () -> T?): T = try {
        open() ?: throw FileNotFoundException("The file cannot be opened")
    } catch (e: SecurityException) {
        throw BackupException(BackupProblem.FOLDER_LOST, cause = e)
    } catch (e: FileNotFoundException) {
        throw BackupException(BackupProblem.FOLDER_LOST, cause = e)
    }
}
