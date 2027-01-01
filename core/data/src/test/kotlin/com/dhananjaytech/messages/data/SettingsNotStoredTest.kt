package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.data.repo.RealSettings
import com.dhananjaytech.messages.model.Unsaved
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.SettingsCodec
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assume.assumeTrue
import org.junit.Test

/** The settings file cannot be written or read: no page may end for that, and nobody may believe that a lock is on. */
class SettingsNotStoredTest : DataTest() {
    /** One run of the app with this settings file. The pauses are long, so that only the test that wants them sees one. */
    private inner class Run(val file: File, vararg pauses: Long = longArrayOf(60_000)) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val settings = RealSettings(file, scope, pauses)
        val told = CopyOnWriteArrayList<Unsaved>()
        init { scope.launch { settings.unsaved.collect { told += it } } }
        val now get() = settings.settings.value
        suspend fun keep(days: Int) = settings.update { it.copy(bin = it.bin.copy(keepDays = days)) }
        suspend fun end() = scope.coroutineContext.job.cancelAndJoin()
    }

    private val own by lazy { File(context.filesDir, "own-${System.nanoTime()}.json") }
    /** The store writes a new file beside the old one first. A folder with something in it stands in its way. */
    private fun full(on: Boolean) { File(own.path + ".tmp").let { if (on) File(it, "x").mkdirs() else it.deleteRecursively() } }

    private suspend fun run(vararg pauses: Long = longArrayOf(60_000), block: suspend Run.() -> Unit) = Run(own, *pauses).let { try { it.settings.loaded(); it.block() } finally { it.end() } }
    private suspend fun until(what: () -> Boolean) = withTimeout(10_000) { while (!what()) delay(10) }

    @Test fun aChangeOnAFullPhoneCountsAtOnceAndIsStoredWhenThereIsRoom() = test {
        run { keep(7) }
        run(50, 50, 50, 50, 50, 50, 50, 50, 50, 50, 50, 50, 50, 50, 50, 50, 50, 50, 50, 50) {
            full(true)
            keep(8)
            settings.update { it.copy(startDone = true) }
            assertEquals(8, now.bin.keepDays)
            assertTrue(now.startDone)
            delay(120)
            assertFalse("keepDays\":8" in own.readText().replace(" ", ""))
            full(false)
            // On this computer the file can be away for a moment while the new one takes its place.
            until { "keepDays\":8" in runCatching { own.readText() }.getOrDefault("").replace(" ", "") }
            assertEquals(listOf(Unsaved.FOR_NOW), told.toList(), "the user hears it once")
        }
        run { assertEquals(8, now.bin.keepDays); assertTrue(now.startDone) }
    }

    /** "The other way round" must not be done twice: once in memory, once in the file. */
    @Test fun eachWaitingChangeIsDoneOnceAndTheNextChangeTakesThemAlong() = test {
        run {
            full(true)
            repeat(3) { settings.update { it.copy(sending = it.sending.copy(groupAsMms = !it.sending.groupAsMms)) } }
            val chosen = now.sending.groupAsMms
            assertEquals(!AppSettings().sending.groupAsMms, chosen)
            full(false)
            keep(9)
            assertEquals(chosen, now.sending.groupAsMms)
        }
        run { assertEquals(!AppSettings().sending.groupAsMms, now.sending.groupAsMms); assertEquals(9, now.bin.keepDays) }
    }

    @Test fun afterThePausesTheReturnToTheAppIsTheNextTry() = test {
        run(1) {
            full(true)
            keep(8)
            delay(300)
            full(false)
            delay(100)
            assertFalse(own.exists(), "the pauses are over")
            settings.writeAgain()
            until { own.exists() }
            // Full a second time is news again.
            full(true)
            keep(10)
            until { told.size == 2 }
        }
    }

    @Test fun aLockThatIsNotStoredIsNotOn() = test {
        run {
            settings.update { it.copy(startDone = true) }
            full(true)
            settings.update { it.copy(lock = it.lock.with(LockScope.MONEY, true)) }
            assertFalse(now.lock.locks(LockScope.MONEY))
            until { told.toList() == listOf(Unsaved.NOT_CHANGED) }
            // Other changes still count, and the lock does not come by itself later.
            keep(8)
            full(false)
            keep(9)
            assertFalse(now.lock.locks(LockScope.MONEY))
            settings.update { it.copy(lock = it.lock.with(LockScope.MONEY, true)) }
            full(true)
            settings.update { it.copy(lock = it.lock.with(LockScope.MONEY, false)) }
            assertTrue(now.lock.locks(LockScope.MONEY), "not taken away either: it would be back at the next start")
        }
    }

    /** A chat gets another id by itself. Its lock goes with it, on a full phone too. */
    @Test fun theLockOfAChatFollowsItAlsoOnAFullPhone() = test {
        run {
            settings.update { it.copy(lock = it.lock.copy(chats = setOf(ConversationId("old"))).with(LockScope.CHOSEN_CHATS, true)) }
            full(true)
            settings.follow { it.copy(lock = it.lock.copy(chats = setOf(ConversationId("new")))) }
            assertEquals(setOf(ConversationId("new")), now.lock.chats)
            full(false)
            keep(9)
        }
        run { assertEquals(setOf(ConversationId("new")), now.lock.chats) }
    }

    @Test fun whoNeedsTheTruthGetsIt() = test {
        run {
            keep(7)
            val text = settings.export()
            full(true)
            assertFailsWith<IOException> { settings.save { it.copy(backup = it.backup.copy(encrypt = true)) } }
            assertFalse(now.backup.encrypt)
            assertFailsWith<IOException> { settings.import(text.replace("\"keepDays\":7", "\"keepDays\":14").also { assertTrue(it != text) }) }
            assertFailsWith<IOException> { settings.reset() }
            assertEquals(7, now.bin.keepDays)
            assertEquals(emptyList(), told.toList(), "the caller says it")

            settings.save { it } // "Are the settings read?" needs no room.
            keep(8)
            settings.save { it }
            assertFailsWith<IOException>("only in memory is not stored") { settings.save { it.copy(bin = it.bin.copy(keepDays = 8)) } }
            full(false)
            settings.save { it.copy(bin = it.bin.copy(keepDays = 8)) }
        }
        run { assertEquals(8, now.bin.keepDays) }
    }

    @Test fun aFolderInThePlaceOfTheFileIsMovedAsideOnce() = test {
        File(own, "inside").mkdirs()
        run {
            assertFalse(settings.known)
            assertFailsWith<IOException> { settings.save { it } }
            settings.update { it.copy(startDone = true) }
            assertTrue(now.startDone)
            assertTrue(own.isFile)
            assertTrue(File(own.path + ".bad/inside").exists(), "nothing is thrown away")
            assertTrue(settings.read())
            assertEquals(emptyList(), told.toList(), "the phone is not full")
        }
        run { assertTrue(now.startDone) }
    }

    @Test fun aFileThatStaysUnreadableIsMovedAsideAfterThePauses() = test {
        run { keep(7) }
        own.setReadable(false)
        assumeTrue("root reads everything", runCatching { own.readText() }.isFailure)
        run(400, 400) {
            keep(8)
            assertEquals(8, now.bin.keepDays)
            delay(200)
            assertFalse(File(own.path + ".bad").exists(), "too early: it may be readable in a moment")
            until { File(own.path + ".bad").exists() && settings.known }
            until { own.canRead() && "8" in own.readText() }
        }
        File(own.path + ".bad").setReadable(true)
        assertTrue("7" in File(own.path + ".bad").readText())
        run { assertEquals(8, now.bin.keepDays) }
    }

    /** The change waits for the real settings and is then done on them, not on the default ones. */
    @Test fun aFileThatIsReadableAgainKeepsItsSettingsAndGetsTheChange() = test {
        run { settings.update { it.copy(startDone = true, bin = it.bin.copy(keepDays = 7), lock = it.lock.with(LockScope.MONEY, true)) } }
        own.setReadable(false)
        assumeTrue("root reads everything", runCatching { own.readText() }.isFailure)
        // Long enough in all that a slow computer does not give up before the file is back.
        run(*LongArray(60) { 500 }) {
            settings.update { it.copy(chats = emptyMap(), otp = it.otp.copy(hideInList = !it.otp.hideInList)) }
            assertFalse(settings.known, "default values may open no lock and delete nothing")
            own.setReadable(true)
            assertTrue(settings.read())
            until { now.bin.keepDays == 7 }
            assertTrue(now.lock.locks(LockScope.MONEY))
            assertEquals(!AppSettings().otp.hideInList, now.otp.hideInList)
            // The change itself must be in the file: the lock was there before, and a run that ends earlier loses what still waits.
            until { SettingsCodec.decode(own.readText())?.otp?.hideInList == !AppSettings().otp.hideInList }
            assertFalse(File(own.path + ".bad").exists())
        }
        run { assertEquals(7, now.bin.keepDays); assertEquals(!AppSettings().otp.hideInList, now.otp.hideInList) }
    }

    @Test fun lockedPagesStayLockedWhileAChangeWaitsForSettingsThatCannotBeRead() = test {
        data.settings.update { it.copy(lock = it.lock.with(LockScope.MONEY, true)) }
        close()
        settingsFile.setReadable(false)
        assumeTrue("root reads everything", runCatching { settingsFile.readText() }.isFailure)
        start()
        data.settings.loaded()
        data.settings.update { it.copy(startDone = true) }
        assertFalse(data.lock.unlocked(LockScope.MONEY).value)
        assertTrue(data.lock.isClosed(LockScope.MONEY))
        assertNull(withTimeoutOrNull(300) { data.settings.read() })
        settingsFile.setReadable(true)
        assertNotNull(withTimeoutOrNull(20_000) { data.settings.read() })
        assertTrue(data.settings.settings.value.startDone)
        assertFalse(data.lock.unlocked(LockScope.MONEY).value)
    }

    /** No stand-in: a disk of 2 MB, filled to its last byte. */
    @Test fun aReallyFullDisk() = test(120) {
        assumeTrue("needs the disk tool of macOS", File("/usr/bin/hdiutil").canExecute())
        // This file switches the test off, for a computer on which the disk tool does not answer.
        assumeTrue("disk images are switched off here", !File("/tmp/no-disk-images").exists())
        val image = File(context.filesDir, "small-${System.nanoTime()}.dmg")
        val disk = File(context.filesDir, "disk-${System.nanoTime()}").apply { mkdirs() }
        tool("create", "-size", "2m", "-fs", "HFS+", "-volname", "small", image.path)
        tool("attach", image.path, "-mountpoint", disk.path, "-nobrowse", "-noautoopen")
        try {
            val file = File(disk, "settings.json")
            Run(file).apply { settings.loaded(); keep(7); end() }
            val filler = File(disk, "filler")
            val error = assertFailsWith<IOException> { filler.outputStream().use { out -> while (true) out.write(ByteArray(512)) } }
            assertTrue("space" in error.message.orEmpty(), "full for another reason: ${error.message}")
            Run(file, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100).run {
                settings.loaded()
                // So long that it needs a new block of the disk.
                val many = (1..400).associate { ConversationId("+9190000${10_000 + it}") to com.dhananjaytech.messages.model.settings.ChatOverrides(hideText = true) }
                settings.update { it.copy(startDone = true, chats = many) }
                assertTrue(now.startDone)
                assertFailsWith<IOException> { settings.save { it.copy(backup = it.backup.copy(encrypt = true)) } }
                settings.update { it.copy(lock = it.lock.with(LockScope.WHOLE_APP, true)) }
                assertFalse(now.lock.locks(LockScope.WHOLE_APP))
                until { Unsaved.NOT_CHANGED in told }
                assertTrue(filler.delete())
                until { "startDone\":true" in file.readText().replace(" ", "") }
                end()
            }
            Run(file).apply { settings.loaded(); assertTrue(now.startDone); assertEquals(400, now.chats.size); assertEquals(7, now.bin.keepDays); end() }
        } finally {
            tool("detach", disk.path, "-force")
            image.delete()
        }
    }

    private fun tool(vararg args: String) {
        val process = ProcessBuilder("/usr/bin/hdiutil", *args).redirectErrorStream(true).start()
        val said = process.inputStream.bufferedReader().readText()
        check(process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0) { "hdiutil ${args.first()}: $said" }
    }
}
