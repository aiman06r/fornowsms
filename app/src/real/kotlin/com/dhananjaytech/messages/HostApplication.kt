package com.dhananjaytech.messages

import android.app.Application
import android.os.UserManager
import android.util.Log
import androidx.work.Configuration
import com.dhananjaytech.messages.backup.BackupEngine
import com.dhananjaytech.messages.backup.BackupHost
import com.dhananjaytech.messages.data.DataLayer
import com.dhananjaytech.messages.data.work.DataOwner
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.telephony.Telephony
import com.dhananjaytech.messages.telephony.TelephonyHost

/**
 * What the real modules need from the Application: receivers and workers find telephony, data and backup here.
 *
 * Nothing is made in `onCreate`. Android can start this process before the first unlock after a restart, to hand over
 * an SMS; then no file or database of the app can be opened, so asking for a part throws, and telephony stores the
 * message on its own (`TelephonyHost.of`). After the unlock the first use makes everything and starts it.
 */
abstract class HostApplication : Application(), TelephonyHost, BackupHost, DataOwner, Configuration.Provider {
    @Volatile private var made: RealParts? = null

    internal val parts: RealParts
        get() {
            check(getSystemService(UserManager::class.java).isUserUnlocked) { "The phone was not unlocked yet" }
            return made ?: make()
        }

    // Kept before the start: when `start()` throws, the next caller gets these parts and not a second set with its own
    // database. They are started once.
    @Synchronized
    private fun make(): RealParts = made ?: RealParts(this).also { made = it; it.start() }

    override val telephony: Telephony get() = parts.telephony
    override val backupEngine: BackupEngine get() = parts.backup
    override val data: DataLayer get() = parts.data

    /**
     * WorkManager starts at its first use, with this. Without the two handlers it throws on its own thread when it cannot
     * open its database (a full disk), and that ends the app, also while an SMS arrives (`ForceStopRunnable.run`, 2.11.2).
     * Its automatic start is taken out in the manifest.
     */
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setInitializationExceptionHandler { Log.e("Messages", "WorkManager did not start: ${it.javaClass.name}") }
            .setSchedulingExceptionHandler { Log.e("Messages", "WorkManager could not plan: ${it.javaClass.name}") }
            .build()

    /** The rows of the first page are on the screen: what waited for them may begin. */
    fun firstRowsDrawn() { made?.firstRowsDrawn() }

    /** The chat that is open in front of the user keeps its look: the AI model waits with it. Null = none, or the app was left. */
    fun chatOnScreen(id: ConversationId?) { made?.data?.modelRead?.chatOnScreen = id?.value }

    /** The same chat once the user is at its newest messages: then it needs no notification. */
    fun chatFollowed(id: ConversationId?) { made?.telephony?.conversationOnScreen = id }

    /** Each touch: the AI model stops reading old messages for a moment. */
    fun userActs() { made?.data?.modelRead?.userActs() }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) made?.closeModel()
    }
}
