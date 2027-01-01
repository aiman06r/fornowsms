package com.dhananjaytech.messages.backup.local

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import androidx.annotation.RequiresApi
import com.dhananjaytech.messages.backup.BackupException
import com.dhananjaytech.messages.backup.BackupProblem
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Documents/Messages on the phone. Android 10 and later let an app write there without a permission and without a
 * question. The files stay when the app is removed, but then they no longer belong to it: after a new installation
 * this class does not see the old ones, and the user must pick one in Android's file window.
 */
@RequiresApi(29)
internal class DocumentsFolder(private val resolver: ContentResolver) : BackupFolder {
    private val all: Uri get() = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    override fun canRename(file: FolderFile) = true

    override fun list(): List<FolderFile> = guarded {
        resolver.query(all, arrayOf(MediaColumns._ID, MediaColumns.DISPLAY_NAME), "${MediaColumns.RELATIVE_PATH} = ?", arrayOf(PATH), null)?.use {
            buildList {
                while (it.moveToNext()) {
                    val uri = ContentUris.withAppendedId(all, it.getLong(0))
                    // Android's list can still name a file that the user deleted, and learns the size only later. So ask the file itself.
                    val size = try { resolver.openFileDescriptor(uri, "r")?.use { file -> file.statSize } } catch (_: FileNotFoundException) { null } catch (_: SecurityException) { null }
                    if (size != null) add(FolderFile(uri.toString(), it.getString(1).orEmpty(), size))
                }
            }
        } ?: throw FileNotFoundException("The folder cannot be read")
    }

    override fun create(name: String, mime: String): FolderFile = guarded {
        val uri = resolver.insert(all, values(name).apply { put(MediaColumns.MIME_TYPE, mime); put(MediaColumns.RELATIVE_PATH, PATH) })
            ?: throw FileNotFoundException("The file could not be made")
        named(uri, name, 0)
    }

    override fun openOut(file: FolderFile): OutputStream = guarded { resolver.openSynced(Uri.parse(file.id)) }

    override fun openIn(file: FolderFile): InputStream = guarded { resolver.openInputStream(Uri.parse(file.id)) ?: throw FileNotFoundException(file.name) }

    override fun rename(file: FolderFile, name: String): FolderFile = guarded {
        val uri = Uri.parse(file.id)
        if (resolver.update(uri, values(name).apply { put(MediaColumns.MIME_TYPE, BackupFiles.mime(BackupFiles.isLocked(name))) }, null, null) != 1) throw IOException("The file could not be renamed")
        named(uri, name, file.size)
    }

    override fun delete(file: FolderFile) { guarded { resolver.delete(Uri.parse(file.id), null, null) } }

    /** Android may choose another name than the one it was asked for. Then no later backup would find this file. */
    private fun named(uri: Uri, name: String, size: Long): FolderFile {
        val given = resolver.query(uri, arrayOf(MediaColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        if (given == name) return FolderFile(uri.toString(), name, size)
        runCatching { resolver.delete(uri, null, null) }
        throw IOException("Android gave the file another name")
    }

    private fun values(name: String) = ContentValues().apply { put(MediaColumns.DISPLAY_NAME, name) }

    private inline fun <T> guarded(action: () -> T): T = try {
        action()
    } catch (e: SecurityException) {
        throw BackupException(BackupProblem.FOLDER_LOST, cause = e)
    } catch (e: FileNotFoundException) {
        throw BackupException(BackupProblem.FOLDER_LOST, cause = e)
    } catch (e: IllegalArgumentException) { // no such storage now
        throw BackupException(BackupProblem.FOLDER_LOST, cause = e)
    } catch (e: IllegalStateException) {
        throw BackupException(BackupProblem.FOLDER_LOST, cause = e)
    }

    companion object {
        val NAME = "${Environment.DIRECTORY_DOCUMENTS}/Messages"
        private val PATH = "$NAME/"
    }
}
