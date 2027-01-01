package com.dhananjaytech.messages.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val STORAGE = "com.android.externalstorage.documents"
private val ON_PHONE = setOf("com.android.providers.downloads.documents", "com.android.providers.media.documents")

/** Where a folder is. Android's window for folders also offers memory cards and the clouds of other apps. */
internal enum class FolderKind { PHONE, CARD, OTHER_APP }

internal fun folderKind(uri: String): FolderKind {
    val tree = Uri.parse(uri)
    return when (tree.authority) {
        STORAGE -> if (treeId(tree)?.substringBefore(':') in setOf("primary", "home")) FolderKind.PHONE else FolderKind.CARD
        in ON_PHONE -> FolderKind.PHONE
        else -> FolderKind.OTHER_APP
    }
}

private fun treeId(tree: Uri): String? = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull()

/**
 * Android's window for files, open in the folder of the backups. After the app was installed again it can no longer see
 * its old files there, so the user picks one by hand.
 */
internal class OpenBackup(private val start: Uri?) : OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent = super.createIntent(context, input).addCategory(Intent.CATEGORY_OPENABLE)
        .apply { if (start != null) putExtra(DocumentsContract.EXTRA_INITIAL_URI, start) }
}

/** The document of the chosen folder, or of [firstFolder] ("Documents/Messages") while none is chosen. */
internal fun backupFolderUri(localFolder: String?, firstFolder: String?): Uri? = when {
    localFolder != null -> Uri.parse(localFolder).let { tree -> treeId(tree)?.let { DocumentsContract.buildDocumentUriUsingTree(tree, it) } }
    firstFolder != null -> DocumentsContract.buildDocumentUri(STORAGE, "primary:$firstFolder")
    else -> null
}

/** "primary:Backups/SMS" is shown as "Backups/SMS"; the root of the phone keeps its own name. */
internal fun folderName(uri: String): String {
    val id = treeId(Uri.parse(uri)) ?: return uri
    return id.substringAfter(':').ifEmpty { id.substringBefore(':') }
}

/** [name] = the memory card or the other app that holds the folder. Null = the phone itself. */
internal class BackupPlace(val kind: FolderKind, val name: String?, val folder: String)

@Composable
internal fun rememberBackupPlace(uri: String): BackupPlace {
    val context = LocalContext.current
    val kind = folderKind(uri)
    val card = stringResource(R.string.settings_place_card)
    val other = stringResource(R.string.settings_place_other)
    val start = BackupPlace(kind, when (kind) { FolderKind.PHONE -> null; FolderKind.CARD -> card; FolderKind.OTHER_APP -> other }, if (kind == FolderKind.OTHER_APP) "" else folderName(uri))
    // The ids of a cloud are no names, so its app is asked for them.
    val place by produceState(start, uri, card, other) {
        value = if (kind != FolderKind.OTHER_APP) start else withContext(Dispatchers.IO) { context.askPlace(Uri.parse(uri), start) }
    }
    return place
}

private fun Context.askPlace(tree: Uri, start: BackupPlace): BackupPlace {
    val app = runCatching { packageManager.resolveContentProvider(tree.authority!!, 0)?.loadLabel(packageManager)?.toString() }.getOrNull()
    val folder = runCatching {
        val document = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        contentResolver.query(document, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()
    return BackupPlace(start.kind, app ?: start.name, folder.orEmpty())
}
