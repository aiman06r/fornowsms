package com.dhananjaytech.messages.testing

import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import org.junit.rules.ExternalResource

/**
 * Counts how often each composable of the app runs, by its name. A composable that Compose skips is not counted, so a
 * second run of a row that shows the same thing is work for nothing.
 */
@OptIn(InternalComposeTracingApi::class)
class Compositions : ExternalResource() {
    private val runs = HashMap<String, Int>()

    override fun before() = Composer.setTracer(
        object : CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                if (info.startsWith("com.dhananjaytech.")) synchronized(runs) { runs.merge(info.substringBefore(" (").substringAfterLast('.'), 1, Int::plus) }
            }
            override fun traceEventEnd() = Unit
        },
    )

    override fun after() = Composer.setTracer(null)

    /** The runs since the last call, the most frequent first. */
    fun take(): Map<String, Int> = synchronized(runs) { runs.entries.sortedByDescending { it.value }.associate { it.key to it.value }.also { runs.clear() } }
}
