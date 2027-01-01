package com.dhananjaytech.messages.plan

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.paging.PagingData
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.LockRepository
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.MoneyRepository
import com.dhananjaytech.messages.model.NotRecognised
import com.dhananjaytech.messages.model.SavedCorrection
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * The rules of `RealLock`, `LockWatch` and `Cover` in :core:data ("Locks" in docs/build/DATA.md), because a feature may
 * not depend on that module. Each part has its own switch, all are closed until the settings are read, and closed Money
 * gives empty lists. A change there must be made here too.
 */
internal class OwnLocks(private val fake: FakeAppGraph) : LockRepository {
    private val opened = HashSet<LockScope>()
    private var now: LockSettings? = null
    private val parts = LockScope.entries.associateWith { MutableStateFlow(false) }
    private val strongest = MutableStateFlow(false)
    private var leftAt: Long? = null

    /** The clock of the phone. */
    var uptime = 0L
    override val unlocked: StateFlow<Boolean> = strongest

    init { fake.scope.launch { fake.settings.settings.collect { changed(it.lock) } } }

    private fun changed(next: LockSettings) {
        if (now?.locks(LockScope.WHOLE_APP) == false && next.locks(LockScope.WHOLE_APP) && leftAt == null) opened += LockScope.WHOLE_APP
        now = next
        show()
    }

    private fun show() {
        val lock = now ?: return
        parts.forEach { (part, open) -> open.value = !lock.locks(part) || part in opened }
        strongest.value = parts.getValue(lock.scope).value
    }

    override fun unlocked(part: LockScope): StateFlow<Boolean> = parts.getValue(part)
    override fun unlock(part: LockScope) { opened += part; show() }
    override fun unlock() { opened += LockScope.entries; show() }
    override fun lockNow() { opened.clear(); show() }

    private val limit get() = fake.settings.settings.value.lock.afterSeconds * 1000L

    /** Closes the locks where the app does it: inside `Activity.onStop` and `Activity.onStart`. */
    val watch = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStopped(activity: Activity) {
            leftAt = uptime
            if (limit <= 0) lockNow()
        }
        override fun onActivityStarted(activity: Activity) {
            if (leftAt?.let { uptime - it >= limit } == true) lockNow()
            leftAt = null
        }
        override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}

/** The dummy app with [OwnLocks], and with Money that is empty while it is closed. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class LockedGraph(fake: FakeAppGraph) : AppGraph by fake {
    override val lock = OwnLocks(fake)
    private fun <T> cover(empty: T, source: () -> Flow<T>): Flow<T> = lock.unlocked(LockScope.MONEY).flatMapLatest { if (it) source() else flowOf(empty) }

    override val money = object : MoneyRepository by fake.money {
        override val accounts: Flow<List<MoneyAccount>> = cover(emptyList()) { fake.money.accounts }
        override val notRecognised: Flow<List<NotRecognised>> = cover(emptyList()) { fake.money.notRecognised }
        override val corrections: Flow<List<SavedCorrection>> = cover(emptyList()) { fake.money.corrections }
        override fun entries(accountId: AccountId?): Flow<PagingData<MoneyEntry>> = cover(PagingData.empty()) { fake.money.entries(accountId) }
        override fun recent(limit: Int): Flow<List<MoneyEntry>> = cover(emptyList()) { fake.money.recent(limit) }
        override fun recent(limit: Int, sim: SimFilter): Flow<List<MoneyEntry>> = cover(emptyList()) { fake.money.recent(limit, sim) }
        override fun entry(messageId: MessageId): Flow<MoneyEntry?> = cover(null) { fake.money.entry(messageId) }
    }
}
