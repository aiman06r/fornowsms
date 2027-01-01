package com.dhananjaytech.messages.telephony

import android.content.BroadcastReceiver
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Lives as long as the process. One failed job never stops the others. */
internal val backgroundScope = CoroutineScope(
    // Only the kind of error: a message text must never reach the log.
    SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> Log.e("Telephony", "background work failed: ${e.javaClass.name}") },
)

/** Android gives a receiver 10 seconds and then calls the app hung. The work may go on after that. */
private const val RECEIVER_LIMIT = 8_000L

/** Does the work off the main thread and keeps the process awake for it as long as Android allows. [begin] = when Android called. */
internal fun BroadcastReceiver.inBackground(begin: Long = SystemClock.elapsedRealtime(), work: suspend () -> Unit) {
    val pending: BroadcastReceiver.PendingResult? = goAsync()
    val job = backgroundScope.launch { work() }
    backgroundScope.launch {
        withTimeoutOrNull(RECEIVER_LIMIT - (SystemClock.elapsedRealtime() - begin)) { job.join() }
        runCatching { pending?.finish() }
    }
}
