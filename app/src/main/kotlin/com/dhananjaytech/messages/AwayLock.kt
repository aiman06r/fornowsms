package com.dhananjaytech.messages

import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings

/**
 * What only the activity knows about leaving. [asked]: see [AwayLock]. [onTop]: Android 10 and later open the list of
 * recent apps without a pause of the page; the page only stops being the first one (`onTopResumedActivityChanged`).
 * The activity calls it with false then, and with true at the return; [MessagesApp] listens.
 */
class Outside(val asked: () -> Boolean = { false }) {
    var onTop: (Boolean) -> Unit = {}
    /** The activity got a new link (`onNewIntent`). For a page that is in front, Android pauses it only to hand that over. */
    var onLink: () -> Unit = {}
}

/**
 * When the app locks again after the user left it. The time counts from the pause, not from the stop: while the list of
 * recent apps is open, Android only pauses the page (from Android 10 on not even that: see [Outside]), and the user can
 * come back from there.
 *
 * [asked] = the app itself has just opened a question of the phone that gives an answer back: a permission, a picker,
 * the phone's PIN page. That is no leaving.
 */
internal class AwayLock(private val graph: AppGraph, private val asked: () -> Boolean) {
    private var pausedAt = 0L
    /** The last pause came from a question that the app itself opened. */
    var own = false
        private set
    private var closedThen = emptyList<LockScope>()
    private var left = false

    fun paused() {
        // Android 10 and later say "no longer the first page" and then, perhaps, the pause: the first of the two counts.
        if (pausedAt != 0L) return
        pausedAt = graph.clock.now()
        own = asked()
        closedThen = PARTS.filterNot { graph.lock.unlocked(it).value }
    }

    /** The page left the screen. "At once" closes the lock now, so nothing of the page is left to draw on the way back. */
    fun stopped(lock: LockSettings, turning: Boolean) {
        left = true
        if (lock.scope != LockScope.OFF && lock.afterSeconds <= 0 && !own && !turning) graph.lock.lockNow()
    }

    /**
     * A new link came. Android pauses a page that is in front for that moment only (a tap on a notification of the app
     * while the app is open): that is no leaving. A page that was away longer, or off the screen, stays "left".
     */
    fun handed() {
        if (!left && graph.clock.now() - pausedAt < HANDED_MS) pausedAt = 0L
    }

    fun resumed(lock: LockSettings) {
        left = false
        if (pausedAt == 0L) return
        val away = graph.clock.now() - pausedAt
        pausedAt = 0L
        if (lock.scope == LockScope.OFF) return
        // The phone's own question can pause the page too: a lock that the owner opened in this time stays open.
        if (closedThen.any { graph.lock.unlocked(it).value }) return
        val limit = lock.afterSeconds * 1000L
        // A phone that was left alone in a picker is not safe for ever.
        if (away >= if (own) maxOf(limit, OWN_QUESTION_MS) else limit) graph.lock.lockNow()
    }

    companion object {
        val PARTS = listOf(LockScope.WHOLE_APP, LockScope.MONEY, LockScope.CHOSEN_CHATS)
        const val OWN_QUESTION_MS = 5 * 60_000L
        const val HANDED_MS = 1_000L
    }
}
