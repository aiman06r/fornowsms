package com.dhananjaytech.messages.data.repo

import android.os.SystemClock
import com.dhananjaytech.messages.model.LockRepository
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

/**
 * Three locks that know nothing of each other: opening the app opens neither Money nor the chosen chats. All of them
 * close when the screen goes off and when the app was away for `lock.afterSeconds`. Closed until the settings are read.
 */
class RealLock(private val settings: RealSettings, private val scope: CoroutineScope, private val uptime: () -> Long = SystemClock::elapsedRealtime) : LockRepository {
    /** The locks the user opened. What is not in here is closed if it is on. */
    private val opened = HashSet<LockScope>()
    private var now: LockSettings? = null
    private val parts = LockScope.entries.associateWith { MutableStateFlow(false) }
    private val strongest = MutableStateFlow(false)
    private var leftAt: Long? = null
    private var timer: Job? = null

    override val unlocked: StateFlow<Boolean> = strongest

    init { scope.launch { settings.lockRead(); settings.settings.collect { changed(it.lock) } } }

    @Synchronized private fun changed(next: LockSettings) {
        // Switching on the lock of the whole app must not close the page the user is on. Money and chats close at once.
        if (now?.locks(LockScope.WHOLE_APP) == false && next.locks(LockScope.WHOLE_APP) && leftAt == null) opened += LockScope.WHOLE_APP
        now = next
        show()
    }

    /** Asked for every message, so it must not wait for the next value of a Flow. */
    @Synchronized fun isClosed(part: LockScope): Boolean = now == null || settings.settings.value.lock.locks(part) && part !in opened

    private fun show() {
        val lock = now ?: return
        parts.forEach { (part, open) -> open.value = !lock.locks(part) || part in opened }
        strongest.value = parts.getValue(lock.scope).value
    }

    override fun unlocked(part: LockScope): StateFlow<Boolean> = parts.getValue(part)
    @Synchronized override fun unlock(part: LockScope) { opened += part; show() }
    @Synchronized override fun unlock() { opened += LockScope.entries; show() }
    @Synchronized override fun lockNow() { opened.clear(); show() }

    // ---- The app on the screen; see LockWatch

    /** No page of the app is on the screen any more. The clock of the locks starts. */
    @Synchronized fun left() {
        leftAt = uptime()
        val wait = limit()
        if (wait <= 0) return lockNow()
        timer?.cancel()
        timer = scope.launch { delay(wait); if (isOver()) lockNow() }
    }

    /** The timer stands still while the phone sleeps, so the time is compared too, before the first page is drawn. */
    @Synchronized fun back() {
        if (isOver()) lockNow()
        timer?.cancel()
        leftAt = null
    }

    @Synchronized private fun isOver() = leftAt?.let { uptime() - it >= limit() } ?: false
    private fun limit() = settings.settings.value.lock.afterSeconds * 1000L
}

/**
 * What the closed locks cover. One rule for every answer of this module: the name of a locked chat and its time stay, as
 * in the inbox, and its words, codes, amounts and files do not. [Mapper] covers what is shown; lists that would tell by
 * the hit alone (search, starred, codes, payments) leave the message out in the query, with [text].
 */
class Cover(private val settings: RealSettings, private val lock: RealLock) {
    fun hides(conversation: String): Boolean = lock.isClosed(LockScope.CHOSEN_CHATS) && (!settings.lockKnown || settings.settings.value.lock.chats.any { it.value == conversation })

    /** The chats that are closed now. Lists are read again when it changes. */
    val chats: Flow<Set<String>> = watch { lock, open -> if (lock.locks(LockScope.CHOSEN_CHATS) && !open(LockScope.CHOSEN_CHATS)) lock.chats.mapTo(HashSet()) { it.value } else emptySet() }
    val money: Flow<Boolean> = watch { lock, open -> lock.locks(LockScope.MONEY) && !open(LockScope.MONEY) }

    private fun <T> watch(look: (LockSettings, (LockScope) -> Boolean) -> T): Flow<T> = flow {
        settings.lockRead()
        emitAll(combine(settings.settings, lock.unlocked(LockScope.CHOSEN_CHATS), lock.unlocked(LockScope.MONEY)) { s, _, _ -> look(s.lock) { !lock.isClosed(it) } })
    }.distinctUntilChanged()

    companion object {
        /** For the queries: one text, because a list of values has a limit. A chat id has no line break. */
        fun text(chats: Set<String>) = if (chats.isEmpty()) "" else chats.joinToString("\n", "\n", "\n")
    }
}
