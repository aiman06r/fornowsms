package com.dhananjaytech.messages.fake

import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.ComposerRepository
import com.dhananjaytech.messages.model.SimRepository
import com.dhananjaytech.messages.model.CategoryRepository
import com.dhananjaytech.messages.model.HomeRepository
import com.dhananjaytech.messages.model.IgnoredRepository
import com.dhananjaytech.messages.model.ReminderRepository
import com.dhananjaytech.messages.model.MoneyRepository
import com.dhananjaytech.messages.model.SearchRepository
import com.dhananjaytech.messages.model.SpamRepository
import com.dhananjaytech.messages.model.CleanUpRepository
import com.dhananjaytech.messages.model.ContactRepository
import com.dhananjaytech.messages.model.BackupRepository
import com.dhananjaytech.messages.model.LockRepository
import com.dhananjaytech.messages.model.PendingUndo
import com.dhananjaytech.messages.model.UndoKind
import com.dhananjaytech.messages.model.UndoRepository
import com.dhananjaytech.messages.model.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** Frozen at the prototype's "now" unless a test moves it. */
class FakeClock(var time: Long = FakeData.NOW, override val zone: String = FakeData.ZONE) : AppClock {
    override fun now(): Long = time
}

/**
 * The whole app on dummy data, in memory. Everything really works: mark read, pin, send, undo, settings.
 * Nothing is saved; a new FakeAppGraph starts from the same data again.
 *
 * [scope] runs the pretend sending. A test passes its own scope to control time.
 */
class FakeAppGraph(
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    override val clock: FakeClock = FakeClock(),
    settings: AppSettings = AppSettings(startDone = true),
) : AppGraph {
    internal val db = MutableStateFlow(FakeData.db())
    private val undoStore = FakeUndo(clock)

    /** Changes the data and offers an undo that puts the old data back. */
    internal fun change(kind: UndoKind, count: Int, block: (FakeDb) -> FakeDb) {
        val before = db.value
        db.update(block)
        if (db.value != before) undoStore.offer(kind, count) { db.value = before }
    }

    internal fun offerUndo(kind: UndoKind, count: Int, undo: suspend () -> Unit) = undoStore.offer(kind, count, undo)

    override val undo: UndoRepository = undoStore
    override val settings = FakeSettings(settings)
    override val conversations: ConversationRepository = FakeConversations(this)
    override val messages: MessageRepository = FakeMessages(this)
    override val composer: ComposerRepository = FakeComposer(this)
    override val sims: SimRepository = FakeSims(this)
    override val categories: CategoryRepository = FakeCategories(this)
    override val home: HomeRepository = FakeHome(this)
    override val reminders: ReminderRepository = FakeReminders(this)
    override val money: MoneyRepository = FakeMoney(this)
    override val search: SearchRepository = FakeSearch(this)
    override val spam: SpamRepository = FakeSpam(this)
    override val cleanUp: CleanUpRepository = FakeCleanUp(this)
    override val contacts: ContactRepository = FakeContacts(this)
    override val backup: BackupRepository = FakeBackup(this)
    override val lock: LockRepository = FakeLock(this)
    override val ignored: IgnoredRepository = FakeIgnored(this)
    override val system = FakeSystem()
}

internal class FakeUndo(private val clock: AppClock) : UndoRepository {
    private val state = MutableStateFlow<PendingUndo?>(null)
    private var action: (suspend () -> Unit)? = null
    private var nextId = 1L
    override val pending: StateFlow<PendingUndo?> = state

    private val ownScreens = mutableSetOf<UndoKind>()
    override fun showsItself(kind: UndoKind, on: Boolean) { if (on) ownScreens += kind else ownScreens -= kind }

    fun offer(kind: UndoKind, count: Int, undo: suspend () -> Unit) {
        action = undo
        state.value = PendingUndo(nextId++, kind, count, clock.now() + 6_000, shownByScreen = kind in ownScreens)
    }

    override suspend fun undo(id: Long) {
        if (state.value?.id != id) return
        val run = action
        dismiss(id)
        run?.invoke()
    }

    override fun dismiss(id: Long) {
        if (state.value?.id == id) {
            state.value = null
            action = null
        }
    }
}
