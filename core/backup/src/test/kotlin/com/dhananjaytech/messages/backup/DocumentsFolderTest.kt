package com.dhananjaytech.messages.backup

import android.app.Application
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore.MediaColumns
import com.dhananjaytech.messages.backup.local.DocumentsFolder
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileNotFoundException
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

/** Against a stand-in for Android's media list. What the real one does with names is only known on a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 36], application = Application::class)
class DocumentsFolderTest {
    @get:Rule val temp = TemporaryFolder()
    private val resolver get() = RuntimeEnvironment.getApplication().contentResolver
    private val media: FakeMedia by lazy { Robolectric.buildContentProvider(FakeMedia::class.java).create(ProviderInfo().also { it.authority = "media" }).get() }
    private val documents get() = AndroidDocuments(resolver)
    private val folder get() = documents.folder(FIRST_FOLDER)

    @Before fun setUp() { media.dir = temp.root }

    @Test @Config(sdk = [28]) fun `before Android 10 there is no folder without a question`() {
        assertNull(documents.firstFolder)
        assertEquals(BackupProblem.FOLDER_LOST, problemOf { folder })
    }

    @Test fun `a backup is written, renamed, read and deleted in Documents`() {
        assertEquals("Documents/Messages", documents.firstFolder)
        assertIs<DocumentsFolder>(folder)
        val file = folder.create("a.zip.unfinished", "application/octet-stream")
        val bytes = picture(100_000)
        folder.openOut(file).use { it.write(bytes) }
        assertEquals(listOf("a.zip.unfinished" to 100_000L), folder.list().map { it.name to it.size })
        val done = folder.rename(folder.list().single(), "a.zip")
        assertEquals("application/zip", media.rows.values.single().mime)
        assertEquals("Documents/Messages/", media.rows.values.single().path)
        assertContentEquals(bytes, folder.openIn(done).use { it.readBytes() })
        assertEquals(listOf("a.zip"), folder.list().map { it.name })
        folder.delete(done)
        assertEquals(0, folder.list().size)
    }

    @Test fun `a file of another folder, or one that was deleted outside the app, is not in the list`() {
        val gone = folder.create("gone.zip", "application/zip")
        folder.create("here.zip", "application/zip")
        media.rows[99] = FakeMedia.Row("other.zip", "Documents/", "application/zip", "app")
        File(temp.root, ContentUris.parseId(Uri.parse(gone.id)).toString()).delete()
        assertEquals(listOf("here.zip"), folder.list().map { it.name })
        assertEquals(BackupProblem.FOLDER_LOST, problemOf { folder.openIn(gone) })
    }

    @Test fun `after a new installation the old files are not seen and not touched`() {
        folder.create("old.zip", "application/zip")
        media.app = "app installed again"
        assertEquals(0, folder.list().size)
        folder.create("new.zip", "application/zip")
        assertEquals(listOf("new.zip"), folder.list().map { it.name })
        assertEquals(setOf("old.zip", "new.zip"), media.rows.values.map { it.name }.toSet())
    }

    @Test fun `another name than the wanted one is a failure and leaves no file`() {
        media.addEnding = ".bin"
        assertFailsWith<java.io.IOException> { folder.create("a.zip.unfinished", "application/octet-stream") }
        assertEquals(0, media.rows.size)
        media.addEnding = ""
        val file = folder.create("a.zip.unfinished", "application/octet-stream")
        media.addEnding = " (1)"
        assertFailsWith<java.io.IOException> { folder.rename(file, "a.zip") }
        assertEquals(0, media.rows.size)
    }

    @Test fun `storage that is not there is said as a lost folder`() {
        media.broken = true
        assertEquals(BackupProblem.FOLDER_LOST, problemOf { folder.list() })
        assertEquals(BackupProblem.FOLDER_LOST, problemOf { folder.create("a.zip", "application/zip") })
    }
}

/** Shows an app only its own files, like Android does without the right to all files. */
class FakeMedia : ContentProvider() {
    data class Row(var name: String, val path: String, var mime: String, val owner: String)
    val rows = sortedMapOf<Long, Row>()
    lateinit var dir: File
    var app = "app"
    var addEnding = ""
    var broken = false

    override fun onCreate() = true
    override fun getType(uri: Uri) = null
    private fun idOf(uri: Uri) = uri.lastPathSegment!!.toLongOrNull()
    private fun ready() { if (broken) throw IllegalArgumentException("Volume external_primary not found") }

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        ready()
        val id = (rows.keys.maxOrNull() ?: 0) + 1
        rows[id] = Row(values!!.getAsString(MediaColumns.DISPLAY_NAME) + addEnding, values.getAsString(MediaColumns.RELATIVE_PATH), values.getAsString(MediaColumns.MIME_TYPE), app)
        File(dir, "$id").createNewFile()
        return ContentUris.withAppendedId(uri, id)
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): MatrixCursor {
        ready()
        val id = idOf(uri)
        val found = rows.filter { (key, row) -> row.owner == app && (id == null || key == id) && (selection == null || row.path == args!!.single().also { check(selection == "relative_path = ?") }) }
        return MatrixCursor(projection!!).apply {
            found.forEach { (key, row) -> addRow(projection.map { if (it == MediaColumns._ID) key else if (it == MediaColumns.DISPLAY_NAME) row.name else error(it) }) }
        }
    }

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?): Int {
        val row = rows[idOf(uri)]?.takeIf { it.owner == app } ?: return 0
        row.name = values!!.getAsString(MediaColumns.DISPLAY_NAME) + addEnding
        row.mime = values.getAsString(MediaColumns.MIME_TYPE)
        return 1
    }

    override fun delete(uri: Uri, selection: String?, args: Array<String>?): Int = if (rows.remove(idOf(uri)) == null) 0 else 1.also { File(dir, "${idOf(uri)}").delete() }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = File(dir, "${idOf(uri)}")
        if (rows[idOf(uri)]?.owner != app || !file.exists()) throw FileNotFoundException()
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }
}
