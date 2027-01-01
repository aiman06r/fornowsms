package com.dhananjaytech.messages.inbox.common

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.MessageId

/**
 * What Home remembers about its own hints: which new messages of companies were looked at, which senders got the offer
 * to mute them, whether the swipe was shown, and whether the messages have sorted themselves into place. Only ids, only on this phone. Without [store] it forgets with the process.
 */
internal class HomeMemory(private val store: SharedPreferences? = null, /** When the app was installed. It asks the phone, so not on the main thread. */ val installedAt: () -> Long = { Long.MAX_VALUE }) {
    /** Newest last. An old id that falls out belongs to a message far down the list. */
    var seen by mutableStateOf(read(SEEN))
        private set
    var asked by mutableStateOf(read(ASKED))
        private set
    var nudged by mutableStateOf(store?.getBoolean(NUDGED, false) == true)
        private set

    /** The rows moved into their places once, at the first visit of all. A phone on which messages were already looked at had its first visit. */
    var sorted = store?.getBoolean(SORTED, false) == true || seen.isNotEmpty()
        private set

    fun see(id: MessageId) {
        if (id.value in seen) return
        seen = (seen + id.value).last(MANY)
        write(SEEN, seen)
    }

    fun ask(id: ConversationId) {
        if (id.value in asked) return
        asked = (asked + id.value).last(MANY)
        write(ASKED, asked)
    }

    fun nudge() {
        nudged = true
        store?.edit()?.putBoolean(NUDGED, true)?.apply()
    }

    fun sort() {
        if (sorted) return
        sorted = true
        store?.edit()?.putBoolean(SORTED, true)?.apply()
    }

    private fun Set<String>.last(n: Int): Set<String> = if (size <= n) this else drop(size - n).toSet()
    private fun read(key: String): Set<String> = store?.getString(key, null)?.split('\n')?.filterTo(LinkedHashSet()) { it.isNotEmpty() } ?: emptySet()
    private fun write(key: String, ids: Set<String>) { store?.edit()?.putString(key, ids.joinToString("\n"))?.apply() }

    companion object {
        const val FILE = "inbox_home"
        const val NUDGED = "nudged"
        const val SORTED = "sorted"
        private const val SEEN = "seen"
        private const val ASKED = "asked"
        private const val MANY = 400

        fun of(context: Context): HomeMemory = context.applicationContext.let { app ->
            HomeMemory(app.getSharedPreferences(FILE, Context.MODE_PRIVATE)) { runCatching { app.packageManager.getPackageInfo(app.packageName, 0).firstInstallTime }.getOrDefault(Long.MAX_VALUE) }
        }
    }
}
