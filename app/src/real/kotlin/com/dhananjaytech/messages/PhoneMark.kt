package com.dhananjaytech.messages

import android.content.Context
import android.util.Log
import com.dhananjaytech.messages.model.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Notices that the settings came from another phone. Android's phone-to-phone move copies `settings.json`
 * (`data_extraction_rules.xml`), and that file names SIMs by the numbers of the old phone. This phone's own id is in a
 * folder that Android never copies; when the id in the settings is another one, every choice that names a SIM is taken
 * out (`AppSettings.forNewPhone`). [check] runs before telephony gets the settings, so nothing is sent before it.
 */
internal class PhoneMark(folder: File, private val settings: SettingsRepository, private val failed: (Exception) -> Unit = {}) {
    // Only the kind of error goes to the log.
    constructor(context: Context, settings: SettingsRepository) :
        this(context.noBackupFilesDir, settings, { Log.e("Messages", "the settings could not be marked for this phone: ${it.javaClass.name}") })

    private val file = File(folder, "phone-id")
    private val once = Mutex()
    /** The id of this phone, when it is stored. */
    @Volatile private var here: String? = null
    /** The SIM choices of another phone are out: what comes later was chosen on this phone. */
    private var clean = false

    /** Call after the settings were read from disk. */
    suspend fun check() = once.withLock {
        if (here != null) return@withLock
        // An id that is there and cannot be read: this phone was marked before. Nothing is decided, the next call tries again.
        val stored = try { if (file.exists()) file.readText().trim() else "" } catch (e: IOException) { return@withLock failed(e) }
        // Null = no room for a new id. A phone without one is not the phone that marked the settings, so its SIMs go now;
        // the settings then carry no mark until a later call can store the id.
        val id = stored.ifEmpty { runCatching { UUID.randomUUID().toString().also(file::writeText) }.getOrNull() }
        val first = !clean
        // The settings file can be unreadable or the disk full. The app must start and send all the same, so the
        // error ends here: nothing is decided, and the next call tries again.
        try {
            settings.update { now ->
                when (now.phoneId) {
                    id -> now
                    null -> now.copy(phoneId = id) // a new install, or settings from before this mark: the same phone
                    else -> (if (first) now.forNewPhone("") else now).copy(phoneId = id)
                }
            }
            clean = true
            here = id
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed(e)
        }
    }

    /**
     * Runs as long as the app. Settings that come in while the app runs (a restored backup, an imported settings file)
     * are on this phone, and what brought them has already taken the SIM choices out: only the id is set again, so the
     * next start does not clean them a second time.
     */
    suspend fun keep() {
        settings.settings.collect { now ->
            check()
            val id = here
            if (id != null && now.phoneId != id) settings.update { it.copy(phoneId = id) }
        }
    }
}
