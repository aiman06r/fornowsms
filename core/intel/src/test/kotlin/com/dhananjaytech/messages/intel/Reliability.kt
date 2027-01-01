package com.dhananjaytech.messages.intel

/** How often a stated confidence is right: "0.9 to 1.0" should be right about nine times in ten or more. */
internal class Reliability {
    private val right = IntArray(BANDS.size)
    private val all = IntArray(BANDS.size)

    fun add(confidence: Float, ok: Boolean) {
        val band = BANDS.indexOfLast { confidence >= it }.coerceAtLeast(0)
        all[band]++
        if (ok) right[band]++
    }

    /** Share right among the answers that the app shows as sure. */
    fun sureShare(): Double = right.drop(SURE).sum().toDouble() / maxOf(1, all.drop(SURE).sum())

    override fun toString() = BANDS.indices.joinToString("\n", "  confidence     right/all   share\n") { i ->
        "  %.1f to %.1f   %4d/%-4d  %5.1f%%".format(BANDS[i], BANDS.getOrElse(i + 1) { 1f }, right[i], all[i], if (all[i] == 0) 0.0 else right[i] * 100.0 / all[i])
    } + "\n  below 0.6: ${all.take(SURE).sum()} messages, ${right.take(SURE).sum()} right\n"

    private companion object {
        val BANDS = floatArrayOf(0f, 0.5f, 0.6f, 0.7f, 0.8f, 0.9f)
        const val SURE = 2
    }
}
