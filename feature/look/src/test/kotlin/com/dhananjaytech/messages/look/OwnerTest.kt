package com.dhananjaytech.messages.look

import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import com.dhananjaytech.messages.design.phone.LocalOwnerCheck
import com.dhananjaytech.messages.design.phone.OwnerCheck
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.BackupRepository
import com.dhananjaytech.messages.model.SettingsImport
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.testing.intoView
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** All settings hold the locks, so nobody may take them out, bring them in or reset them but the owner of the phone. */
internal class OwnerTest : Stage() {
    @get:Rule val folder = TemporaryFolder()

    private class Phone(override val ready: Boolean = true, var passes: Boolean = true) : OwnerCheck {
        var asked = 0
        override fun ask(title: String, onResult: (Boolean) -> Unit) { asked++; onResult(passes) }
    }

    /** The phone's page for a file: it opens once for each tap that got so far, and gives [file]. */
    private inner class Files(val file: File) : ActivityResultRegistryOwner {
        var opened = 0
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                opened++
                @Suppress("UNCHECKED_CAST")
                dispatchResult(requestCode, Uri.fromFile(file) as O)
            }
        }
    }

    private val locked = LockSettings(scope = LockScope.WHOLE_APP, also = setOf(LockScope.MONEY))
    private val files by lazy { Files(folder.newFile("settings.json")) }

    /** Files go through the backup, which leaves out what belongs to another phone, such as its SIMs. */
    private class Backup(base: BackupRepository) : BackupRepository by base {
        val written = mutableListOf<String>()
        val read = mutableListOf<String>()
        /** Null = the file is no settings file. */
        var brings: (suspend () -> Unit)? = {}
        override suspend fun exportSettings(uri: String) { written += uri }
        override suspend fun importSettings(uri: String, allowLock: Boolean): SettingsImport {
            if (!allowLock) return SettingsImport.CONFIRM_LOCK
            read += uri
            brings?.invoke()
            return if (brings == null) SettingsImport.FAILED else SettingsImport.IMPORTED
        }
    }
    private lateinit var backup: Backup

    private fun open(phone: Phone, lock: LockSettings = locked): FakeAppGraph {
        val graph = graph { it.copy(lock = lock) }
        backup = Backup(graph.backup)
        val held = object : AppGraph by graph { override val backup = this@OwnerTest.backup }
        show(held) {
            CompositionLocalProvider(LocalOwnerCheck provides phone, LocalActivityResultRegistryOwner provides files) { DeveloperOptionsScreen(held, {}, {}) }
        }
        return graph
    }

    private fun tap(text: String) { rule.onNodeWithText(text).intoView().performClick(); settle() }

    /** Files are read and written on another thread. */
    private fun settle() = repeat(5) { Thread.sleep(20); rule.waitForIdle() }

    private fun reset() {
        tap("Reset everything")
        rule.onAllNodesWithText("Reset").onLast().performClick()
        settle()
    }

    @Test fun exportAsksTheOwner() {
        val phone = Phone()
        open(phone)
        tap("Export settings")
        assertEquals(1, phone.asked)
        assertEquals(listOf(Uri.fromFile(files.file).toString()), backup.written)
    }

    @Test fun aCancelledExportWritesNothing() {
        val phone = Phone(passes = false)
        open(phone)
        tap("Export settings")
        assertEquals(1, phone.asked)
        assertEquals(0, files.opened)
        assertEquals(emptyList<String>(), backup.written)
    }

    @Test fun importingLocksWithoutAScreenLockWaitsForConfirmation() {
        val graph = open(Phone(ready = false), LockSettings())
        backup.brings = { graph.settings.update { it.copy(lock = locked) } }
        tap("Import settings")
        rule.onNodeWithText("This phone has no screen lock", substring = true).assertExists()
        rule.onNodeWithText("Open settings").assertExists()
        assertEquals(LockScope.OFF, graph.now.lock.scope)
        rule.onNodeWithText("Cancel").performClick()
        settle()
        assertEquals(LockScope.OFF, graph.now.lock.scope)
        tap("Import settings")
        rule.onNodeWithText("Restore").performClick()
        settle()
        assertEquals(locked, graph.now.lock)
        assertEquals(1, backup.read.size)
    }

    @Test fun importAsksTheOwner() {
        val phone = Phone()
        val graph = open(phone)
        tap("Import settings")
        assertEquals(1, phone.asked)
        assertEquals(listOf(Uri.fromFile(files.file).toString()), backup.read)
        rule.onNodeWithText("Settings imported").assertExists()
        // Nothing went past the backup into the settings.
        assertEquals(locked, graph.now.lock)
    }

    @Test fun aWrongFileSaysSo() {
        open(Phone())
        backup.brings = null
        tap("Import settings")
        rule.onNodeWithText("This is not a settings file").assertExists()
        rule.onNodeWithText("Undo").assertDoesNotExist()
    }

    @Test fun aCancelledImportKeepsTheLock() {
        val phone = Phone(passes = false)
        val graph = open(phone)
        tap("Import settings")
        assertEquals(1, phone.asked)
        assertEquals(0, files.opened)
        assertEquals(locked, graph.now.lock)
    }

    @Test fun resetAsksTheOwner() {
        val phone = Phone()
        val graph = open(phone)
        reset()
        assertEquals(1, phone.asked)
        assertEquals(LockScope.OFF, graph.now.lock.scope)
        // Undo brings the lock back, and nobody has to prove anything for a stronger lock.
        tapUndo()
        assertEquals(1, phone.asked)
        assertEquals(locked, graph.now.lock)
    }

    @Test fun aCancelledResetKeepsEverything() {
        val phone = Phone(passes = false)
        val graph = open(phone)
        val before = graph.now
        reset()
        assertEquals(1, phone.asked)
        assertEquals(before, graph.now)
    }

    /** An import that brings a lock can be undone only by the owner. */
    @Test fun undoCannotTakeALockAway() {
        val phone = Phone(passes = false)
        val graph = open(phone, LockSettings())
        backup.brings = { graph.settings.update { it.copy(lock = locked) } }
        tap("Import settings")
        assertEquals("no lock is on, so there is nothing to protect", 0, phone.asked)
        assertEquals(locked, graph.now.lock)
        tapUndo()
        assertEquals(1, phone.asked)
        assertEquals(locked, graph.now.lock)
    }

    @Test fun withoutALockNobodyIsAsked() {
        val phone = Phone(passes = false)
        val graph = open(phone, LockSettings())
        tap("Export settings")
        assertEquals(1, backup.written.size)
        // "Settings saved" lies over the last row for three seconds.
        rule.mainClock.advanceTimeBy(4_000)
        reset()
        assertEquals(0, phone.asked)
        assertFalse(graph.now.look == still)
    }

    @Test fun aLockOfOneChatIsEnoughToAsk() {
        val phone = Phone(passes = false)
        val graph = open(phone, LockSettings(scope = LockScope.CHOSEN_CHATS, chats = setOf(aai)))
        reset()
        assertEquals(1, phone.asked)
        assertEquals(setOf(aai), graph.now.lock.chats)
    }

    private fun tapUndo() { rule.onNodeWithText("Undo").performClick(); settle() }
}
