package com.dhananjaytech.messages.data.repo

import com.dhananjaytech.messages.data.db.FlagRow
import com.dhananjaytech.messages.data.db.MetaRow
import com.dhananjaytech.messages.data.index.Indexer
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CleanUpRepository
import com.dhananjaytech.messages.model.UndoKind
import com.dhananjaytech.messages.model.settings.BinSettings
import com.dhananjaytech.messages.model.settings.CleanUpRule
import com.dhananjaytech.messages.model.settings.CleanUpSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext

/** Automatic deleting. What it may take is written at `AUTOMATIC` in MessageDao; everything goes through the bin. */
class RealCleanUp(
    private val indexer: Indexer, private val conversations: RealConversations, private val marks: Marks, private val undo: UndoCenter,
    private val settings: RealSettings, private val clock: AppClock,
) : CleanUpRepository {
    private val dao = indexer.db.messages()
    private val user = indexer.db.user()
    private val guard = indexer.clockGuard

    override fun preview(rule: CleanUpRule): Flow<Int> =
        dao.countDue(rule.category.value, clock.now() - rule.olderThanDays * DAY, null).distinctUntilChanged()

    // One query per category. Offers can qualify by age, expiry or both, but count only once.
    private data class Target(val category: String, val before: Long?, val expiredBefore: Long?)

    private fun targets(choice: CleanUpSettings): List<Target> {
        val now = clock.now()
        val rules = choice.rules.filter { it.on }.groupBy { it.category }
        val categories = if (choice.deleteExpiredOffers) rules.keys + CategoryId.OFFERS else rules.keys
        return categories.map { category ->
            val days = rules[category]?.minOf { it.olderThanDays }
            val expired = now.takeIf { choice.deleteExpiredOffers && category == CategoryId.OFFERS }
            Target(category.value, days?.let { now - it * DAY }, expired)
        }
    }

    override fun preview(choice: CleanUpSettings): Flow<Int> {
        val counts = targets(choice).map { dao.countDue(it.category, it.before, it.expiredBefore) }
        return if (counts.isEmpty()) flowOf(0) else combine(counts) { it.sum() }.distinctUntilChanged()
    }

    /** The user pressed "clean up now", so this one can be undone. */
    override suspend fun runNow(maximum: Int): Int = withContext(Dispatchers.Default) {
        val rows = conversations.deleteByRule { due().takeIf { it.size <= maximum }.orEmpty() }
        conversations.offerBack(rows, rows.size, UndoKind.CLEAN_UP)
        rows.size
    }

    suspend fun runInBackground(): Int = if (clockWasSet()) 0 else conversations.deleteByRule { due() }.size

    /** Call inside a change. */
    private suspend fun due(): List<FlagRow> = targets(settings.settings.value.cleanUp).flatMap {
        dao.due(it.category, it.before, it.expiredBefore)
    }

    suspend fun deleteOldCodes(): Int {
        if (settings.settings.value.otp.autoDelete.hours == null || clockWasSet()) return 0
        // Asked again inside the change: it may have been switched off while this waited.
        return conversations.deleteByRule { settings.settings.value.otp.autoDelete.hours?.let { dao.oldCodes(clock.now() - it * HOUR) }.orEmpty() }.size
    }

    private suspend fun clockWasSet(): Boolean = indexer.change { guard.check(); guard.quietUntil() } > clock.now()

    /** When the next code must go. Null = none, or the setting is off. */
    suspend fun nextCodeAt(): Long? = settings.settings.value.otp.autoDelete.hours?.let { hours -> dao.oldestCode()?.let { maxOf(it + hours * HOUR, guard.quietUntil()) } }

    /** Empties what stayed in the bin long enough. Only here do messages leave Android's store without the user's own tap. */
    suspend fun purge(): Int {
        if (!settings.read()) return 0
        indexer.change { guard.check() }
        var gone = 0
        while (true) {
            val held = undo.held()
            val rows = dao.toPurge(clock.now(), 500 + held.size).filter { it.row !in held }.take(500)
            val erased = if (rows.isEmpty()) 0 else marks.erase(rows, due = { keep(settings.settings.value.bin.keepDays) }) ?: 0
            if (erased == 0) return gone
            gone += erased
        }
    }

    /**
     * Another bin time: every end moves by the difference. It does not start again from the day of deleting, because
     * messages from a backup were deleted long ago and came back today. A shorter time leaves at least one day.
     */
    suspend fun keepFor(days: Int) = indexer.change { guard.check(); keep(days) }

    /** Call inside a change. */
    private suspend fun keep(days: Int) {
        val old = user.meta(KEEP)?.toIntOrNull() ?: BinSettings().keepDays
        user.put(MetaRow(KEEP, days.toString()))
        if (days != old) dao.shiftPurge((days - old) * DAY, notBefore = if (days < old) clock.now() + DAY else 0)
    }

    companion object {
        private const val HOUR = 3_600_000L
        private const val DAY = 24 * HOUR
        /** In the meta table: the bin time that the ends in the bin were made with. */
        const val KEEP = "keepDays"
    }
}
