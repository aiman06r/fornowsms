package com.dhananjaytech.messages.data.repo

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import com.dhananjaytech.messages.model.SettingsRepository
import com.dhananjaytech.messages.model.Unsaved
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.settings.SettingsCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** The parts of "all settings" that live in the database: tabs, sorting rules and block rules. */
interface SettingsExtras {
    /** Adds them to the settings file, which ignores names it does not know. */
    suspend fun addTo(json: String): String
    suspend fun readFrom(json: String)
    suspend fun reset()
}

/**
 * Settings in one file. DataStore writes a new file and then renames it, so a crash leaves the old or the new one, never half.
 *
 * A change that cannot be stored (a full phone, a damaged file) counts in memory and waits in [waiting]. It is tried
 * again after [pauses], at the next change and when the app comes back to the screen ([writeAgain]).
 */
class RealSettings(private val file: File, private val scope: CoroutineScope, private val pauses: LongArray = RETRY) : SettingsRepository {
    private val store: DataStore<AppSettings> = DataStoreFactory.create(
        SettingsFile { AppSettings(lock = copiedLock() ?: LockSettings()) },
        // An unreadable file is kept next to the new one: it can still be looked at or imported.
        ReplaceFileCorruptionHandler { runCatching { file.copyTo(File(file.path + ".bad"), overwrite = true) }; AppSettings(lock = copiedLock() ?: LockSettings()) },
        scope = scope, produceFile = { file },
    )
    private val current = MutableStateFlow(AppSettings())
    private enum class Reading { FIRST, TRYING, GIVEN_UP, READ }
    private val reading = MutableStateFlow(Reading.FIRST)

    /**
     * What is locked stands in a second file too. When the settings cannot be read, are damaged or begin again, the locks
     * stay as they were, and who has none sees everything.
     */
    private val lockFile = File(file.path + ".lock")
    private fun copiedLock(): LockSettings? = runCatching { SettingsCodec.decode(lockFile.readText())?.lock }.getOrNull()
    private val locksKnown = MutableStateFlow(false)
    /** False as long as neither file says what is locked: then everything is. */
    val lockKnown: Boolean get() = locksKnown.value
    suspend fun lockRead() { locksKnown.first { it } }
    private fun isRead() { reading.value = Reading.READ; locksKnown.value = true }

    /** No copy is better than an old one: without it everything is closed until the settings are read. */
    private fun copyLock(lock: LockSettings) {
        if (lock == copiedLock()) return
        val done = runCatching { File(lockFile.path + ".tmp").let { new -> new.writeText(SettingsCodec.encode(AppSettings(lock = lock))); new.renameTo(lockFile) } }
        if (done.getOrNull() != true) lockFile.delete()
    }
    override val settings: StateFlow<AppSettings> = current
    var extras: SettingsExtras? = null

    /** The store tells its news late. An old value after [update] would open or close a lock for a moment, so the newest one is read here. */
    private val one = Mutex()

    // Under [one]. The changes themselves wait, not their result: a file that can be read again gets them on its own values.
    private val waiting = ArrayList<(AppSettings) -> AppSettings>()
    private var later: Job? = null
    private var toldFull = false
    private var movedAside = false
    private val news = Channel<Unsaved>(Channel.CONFLATED)
    override val unsaved: Flow<Unsaved> = news.receiveAsFlow()

    init {
        scope.launch {
            var tries = 0
            while (true) {
                try {
                    store.data.collect {
                        // The copy too: between the reading and the writing of it no newer lock may be saved.
                        locked { val stored = store.data.first(); current.value = withWaiting(stored); if (waiting.isNotEmpty()) writeLater(); copyLock(stored.lock) }
                        isRead()
                    }
                } catch (_: IOException) {
                    // The app starts with the default values. A change waits until the file can be read, so it loses nothing.
                    if (!locksKnown.value) withContext(Dispatchers.IO) { copiedLock() }?.let { lock -> one.withLock { if (reading.value != Reading.READ) current.value = current.value.copy(lock = lock) }; locksKnown.value = true }
                    if (reading.value != Reading.READ) reading.value = if (tries < pauses.size) Reading.TRYING else Reading.GIVEN_UP
                }
                delay(pauses[tries++.coerceAtMost(pauses.lastIndex)])
            }
        }
    }

    /** The splash screen waits for this, so that the theme never flashes. Default values while the file cannot be read. */
    suspend fun loaded(): AppSettings { reading.first { it != Reading.FIRST }; return current.value }

    /**
     * For what must not follow a default value by mistake: locks and automatic deleting. Waits until the file is read.
     * False when that failed for more than half a minute.
     */
    suspend fun read(): Boolean = reading.first { it == Reading.READ || it == Reading.GIVEN_UP } == Reading.READ

    /** False while the values are the default ones only because the file could not be read. */
    val known: Boolean get() = reading.value == Reading.READ

    /** A receiver uses its own timeout. A later successful read must still reach its long-lived observers. */
    suspend fun verified() { reading.first { it == Reading.READ } }

    override suspend fun update(change: (AppSettings) -> AppSettings) = change(change, lockToo = false)

    /** For a chat that got another id by itself: its lock goes with it, on a full phone too. */
    suspend fun follow(change: (AppSettings) -> AppSettings) = change(change, lockToo = true)

    private suspend fun change(change: (AppSettings) -> AppSettings, lockToo: Boolean) = locked {
        if (write(change)) return@locked
        val before = current.value
        val next = change(before)
        if (!lockToo && next.lock != before.lock) {
            news.trySend(Unsaved.NOT_CHANGED)
            return@locked
        }
        current.value = next
        waiting += change
        // Never readable as a file again. A file that cannot be read for a moment gets its time, see [writeLater].
        if (file.isDirectory && moveAside() && write()) return@locked
        tellFull()
        writeLater()
    }

    override suspend fun save(change: (AppSettings) -> AppSettings) = locked {
        try {
            writeAll(change)
        } catch (e: IOException) {
            // Another change can wait for room. This one is stored all the same when the file already says the same.
            val stored = store.data.first()
            val now = withWaiting(stored)
            if (change(stored) != stored || change(now) != now) throw e
            current.value = now
            isRead()
        }
    }

    /** The app is on the screen again: the user may have made room. */
    fun writeAgain() { scope.launch { locked { if (waiting.isNotEmpty() && !write()) writeLater() } } }

    /** To its end, also when the page that asked is closed: else a change could be in the file and still wait. */
    private suspend fun locked(block: suspend () -> Unit) = one.withLock { withContext(NonCancellable + Dispatchers.IO) { block() } }

    /** A change was made for the values in memory. One that fails on those of the file is left out: it must not stop the reading. */
    private fun withWaiting(stored: AppSettings) = waiting.fold(stored) { all, next -> runCatching { next(all) }.getOrDefault(all) }

    private suspend fun writeAll(change: (AppSettings) -> AppSettings) {
        // The copy of the locks goes first: a process that ends in between must not leave an older one beside the new settings.
        try { current.value = store.updateData { change(withWaiting(it)).also { new -> copyLock(new.lock) } } } catch (e: IOException) { copyLock(current.value.lock); throw e }
        isRead()
        waiting.clear()
        toldFull = false
        news.tryReceive()
    }

    private suspend fun write(change: (AppSettings) -> AppSettings = { it }): Boolean = try { writeAll(change); true } catch (_: IOException) { false }

    private fun writeLater() {
        if (later != null) return
        later = scope.launch {
            pauses.forEachIndexed { i, pause ->
                delay(pause)
                var over = false
                locked {
                    val last = i == pauses.lastIndex
                    over = waiting.isEmpty() || write() || last && !canBeRead() && moveAside() && write()
                    if (!over) tellFull()
                    if (over || last) later = null
                }
                if (over) return@launch
            }
        }
    }

    /** Not for a file that cannot be read: that is no full phone, and it is repaired after the pauses. */
    private fun tellFull() {
        if (toldFull || !canBeRead()) return
        toldFull = true
        news.trySend(Unsaved.FOR_NOW)
    }

    private fun canBeRead() = !file.exists() || runCatching { file.inputStream().use { it.read() } }.isSuccess

    /** The damaged file stays beside the new one. Once in a run: a second time it is the disk, not the file. */
    private fun moveAside(): Boolean {
        if (movedAside) return false
        movedAside = true
        val bad = File(file.path + ".bad")
        return file.renameTo(bad) || bad.deleteRecursively() && file.renameTo(bad)
    }

    override suspend fun export(): String = SettingsCodec.encode(loaded()).let { extras?.addTo(it) ?: it }

    override suspend fun import(json: String): Boolean {
        val new = SettingsCodec.decode(json) ?: return false
        save { new.copy(startDone = it.startDone || new.startDone) }
        extras?.readFrom(json)
        return true
    }

    override suspend fun reset() { save { AppSettings(startDone = it.startDone) }; extras?.reset() }

    private companion object { val RETRY = longArrayOf(1_000, 5_000, 30_000) }

    private class SettingsFile(private val new: () -> AppSettings) : Serializer<AppSettings> {
        override val defaultValue get() = new()
        override suspend fun readFrom(input: InputStream): AppSettings {
            val text = input.readBytes().decodeToString()
            return if (text.isBlank()) throw CorruptionException("empty settings file") else SettingsCodec.decode(text) ?: throw CorruptionException("unreadable settings file")
        }
        override suspend fun writeTo(t: AppSettings, output: OutputStream) = output.write(SettingsCodec.encode(t).encodeToByteArray())
    }
}
