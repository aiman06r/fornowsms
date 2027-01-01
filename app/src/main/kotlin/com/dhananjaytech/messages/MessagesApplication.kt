package com.dhananjaytech.messages

import com.dhananjaytech.messages.model.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/**
 * Holds the one AppGraph of the app. Screens get it from MainActivity as a parameter; nothing else reads it from here.
 *
 * The graph is made at its first use, never in `onCreate`: Android can start this process before the phone is
 * unlocked for the first time after a restart (to receive an SMS), and then no file or database may be opened.
 * [HostApplication] is what the real modules need from the Application: `src/real` or `src/uiOnly`.
 */
class MessagesApplication : HostApplication() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var made: Deferred<AppGraph>? = null

    /** The first call begins to make the graph, beside the main thread. An error comes out at `await`. */
    @Synchronized
    fun graph(): Deferred<AppGraph> =
        made ?: scope.async { createGraph(this@MessagesApplication) }.also { made = it } // debug: src/debug/GraphChoice.kt, release: src/release/GraphChoice.kt

    /** Null = this app did not come from Google Play. For the main thread. */
    internal val updates: Updates? by lazy { playUpdates(this) } // src/play or src/noPlay

    /** Debug builds only: the next use of [graph] makes a new one. */
    @Synchronized
    internal fun forgetGraph() { made = null }
}
