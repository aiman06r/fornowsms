package com.dhananjaytech.messages.backup.local

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.dhananjaytech.messages.backup.BackupException
import com.dhananjaytech.messages.backup.BackupProblem
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** One file in the folder. [id] is only for the folder that gave it. */
data class FolderFile(val id: String, val name: String, val size: Long)

/** The folder that the user picked. Every function throws FOLDER_LOST when the folder is gone or the grant was taken back. */
internal interface BackupFolder {
    /** False on places that cannot rename, such as some cloud folders. */
    fun canRename(file: FolderFile): Boolean
    fun list(): List<FolderFile>
    fun create(name: String, mime: String): FolderFile
    fun openOut(file: FolderFile): OutputStream
    fun openIn(file: FolderFile): InputStream
    fun rename(file: FolderFile, name: String): FolderFile
    fun delete(file: FolderFile)
}

/** A folder from Android's file picker (ACTION_OPEN_DOCUMENT_TREE) with a kept grant. */
internal class PickedFolder(private val resolver: ContentResolver, private val tree: Uri) : BackupFolder {
    private val root: Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    override fun canRename(file: FolderFile): Boolean = guarded {
        resolver.query(Uri.parse(file.id), arrayOf(Document.COLUMN_FLAGS), null, null, null)?.use {
            it.moveToFirst() && it.getInt(0) and Document.FLAG_SUPPORTS_RENAME != 0
        } ?: false
    }

    override fun list(): List<FolderFile> = guarded {
        // Some providers answer an empty list for a folder that is gone, so look at the folder itself first.
        val exists = resolver.query(root, arrayOf(Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { it.moveToFirst() } ?: false
        if (!exists) throw FileNotFoundException("The folder is gone")
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE)
        resolver.query(children, columns, null, null, null)?.use {
            buildList { while (it.moveToNext()) add(FolderFile(DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0)).toString(), it.getString(1).orEmpty(), it.getLong(2))) }
        } ?: throw FileNotFoundException("The folder cannot be read")
    }

    override fun create(name: String, mime: String): FolderFile = guarded {
        val uri = DocumentsContract.createDocument(resolver, root, mime, name) ?: throw FileNotFoundException("The file could not be made")
        FolderFile(uri.toString(), name, 0)
    }

    override fun openOut(file: FolderFile): OutputStream = guarded { resolver.openSynced(Uri.parse(file.id)) }

    override fun openIn(file: FolderFile): InputStream = guarded { resolver.openInputStream(Uri.parse(file.id)) ?: throw FileNotFoundException(file.name) }

    override fun rename(file: FolderFile, name: String): FolderFile = guarded {
        val uri = DocumentsContract.renameDocument(resolver, Uri.parse(file.id), name) ?: throw IOException("The file could not be renamed")
        file.copy(id = uri.toString(), name = name)
    }

    override fun delete(file: FolderFile) {
        guarded { DocumentsContract.deleteDocument(resolver, Uri.parse(file.id)) }
    }

    private inline fun <T> guarded(action: () -> T): T = try {
        action()
    } catch (e: SecurityException) {
        throw BackupException(BackupProblem.FOLDER_LOST, cause = e)
    } catch (e: FileNotFoundException) {
        throw BackupException(BackupProblem.FOLDER_LOST, cause = e)
    } catch (e: IllegalArgumentException) { // "Unknown root" after the card was taken out
        throw BackupException(BackupProblem.FOLDER_LOST, cause = e)
    } catch (e: IllegalStateException) {
        throw BackupException(BackupProblem.FOLDER_LOST, cause = e)
    }
}

/** Closing waits until the bytes are on the card, so that the check afterwards reads what is really there. */
internal fun ContentResolver.openSynced(uri: Uri): OutputStream {
    val descriptor = openFileDescriptor(uri, "wt") ?: throw FileNotFoundException(uri.toString())
    return object : FilterOutputStream(FileOutputStream(descriptor.fileDescriptor)) {
        override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
        override fun close() = descriptor.use {
            out.flush()
            runCatching { it.fileDescriptor.sync() } // a pipe to a cloud folder cannot do this
            Unit
        }
    }
}
