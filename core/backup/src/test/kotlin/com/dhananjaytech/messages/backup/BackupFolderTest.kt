package com.dhananjaytech.messages.backup

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.net.Uri
import android.os.Bundle
import com.dhananjaytech.messages.backup.local.FolderFile
import com.dhananjaytech.messages.backup.local.PickedFolder
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import kotlin.test.assertNotNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class BackupFolderTest {
    @Test fun `a rename that Android does not confirm is a failure`() {
        Robolectric.buildContentProvider(NoRename::class.java).create(ProviderInfo().also { it.authority = "files" })
        val folder = PickedFolder(RuntimeEnvironment.getApplication().contentResolver, Uri.parse("content://files/tree/root"))
        val file = FolderFile("content://files/tree/root/document/a", "a.zip.unfinished", 1)
        assertNotNull(problemOf { try { folder.rename(file, "a.zip") } catch (e: IOException) { throw BackupException(e.toProblem(), cause = e) } })
    }
}

/** Android gives null for a rename that failed in some ways. */
class NoRename : ContentProvider() {
    override fun onCreate() = true
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle = throw IOException("The card is read only")
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?) = null
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}
