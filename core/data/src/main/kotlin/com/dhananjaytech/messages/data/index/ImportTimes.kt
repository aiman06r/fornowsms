package com.dhananjaytech.messages.data.index

/** Where the time of a long read goes. One log line at its end; it holds numbers only. */
class ImportTimes {
    private val sums = LinkedHashMap<String, Long>()

    suspend fun <T> of(part: String, block: suspend () -> T): T {
        val from = System.nanoTime()
        try { return block() } finally { synchronized(sums) { sums.merge(part, System.nanoTime() - from, Long::plus) } }
    }

    fun clear() = synchronized(sums) { sums.clear() }
    override fun toString() = synchronized(sums) { sums.entries.joinToString(", ") { "${it.key} ${it.value / 1_000_000}" } }
}
