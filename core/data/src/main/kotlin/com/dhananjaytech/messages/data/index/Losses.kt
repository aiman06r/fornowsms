package com.dhananjaytech.messages.data.index

/**
 * After a restart Android 14 and later can leave out every message whose SIM it does not know yet, without an error.
 * So a sudden big loss is believed only when three looks agree: at once, after 30 seconds and after 5 minutes.
 * [ms] = time since the phone started.
 */
class Losses(private val ms: () -> Long) {
    /** The messages of one source that Android does not show, out of [known]. */
    class Missing(val rows: Set<Long>, val known: Int) { val big get() = rows.size > FEW && rows.size * 20L > known }

    private class Case(val since: Long, var rows: Set<Long>, var looks: Int = 1)
    private var case: Case? = null

    /** Rows that must stay for now. [whole] = every source answered; only then does a look count. */
    @Synchronized fun hold(missing: List<Missing>, whole: Boolean): Set<Long> {
        val rows = missing.flatMapTo(HashSet()) { it.rows }
        val open = case
        if (!whole) return if (open != null || missing.any { it.big }) rows else emptySet()
        if (open != null) open.rows = open.rows intersect rows
        if (open == null || open.rows.isEmpty()) {
            case = if (missing.any { it.big }) Case(ms(), rows) else null
            return if (case == null) emptySet() else rows
        }
        if (ms() < open.since + LOOKS[open.looks - 1] || ++open.looks <= LOOKS.size) return rows
        case = null
        return rows - open.rows
    }

    /** Time until the next look, or null when nothing is in doubt. */
    @Synchronized fun nextIn(): Long? = case?.let { (it.since + LOOKS[it.looks - 1] - ms()).coerceAtLeast(0) }

    companion object {
        /** So many at once may always go: a person deleted them in another app. */
        const val FEW = 20
        private val LOOKS = longArrayOf(30_000, 300_000)
    }
}
