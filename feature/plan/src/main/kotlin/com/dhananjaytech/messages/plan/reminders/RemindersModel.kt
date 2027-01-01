package com.dhananjaytech.messages.plan.reminders

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.IndexPhase
import com.dhananjaytech.messages.model.IndexState
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.SystemState
import com.dhananjaytech.messages.plan.common.Load
import com.dhananjaytech.messages.plan.common.Problems
import com.dhananjaytech.messages.plan.common.attempt
import com.dhananjaytech.messages.plan.common.days
import com.dhananjaytech.messages.plan.common.failure
import com.dhananjaytech.messages.plan.common.loadFlow
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class RemindersUi(
    val now: Long,
    val today: LocalDate,
    val agenda: Agenda,
    val done: Done,
    /** The bills that are still to pay, see [billsToPay]. */
    val bills: List<Reminder>,
    val toPay: List<Money>,
    val hideAmounts: Boolean,
    val dateStrip: Boolean,
    val use24Hour: Boolean?,
    val categories: List<Category>,
    val system: SystemState,
    val reading: IndexState?,
)

/** What is behind the user, newest first, in groups by month. */
@Immutable
class Done(val months: List<Pair<YearMonth?, List<Reminder>>>) {
    val count: Int = months.sumOf { it.second.size }
}

/** So many rows have their names before the page is shown. The others get theirs when they come near. */
private const val SCREENFUL = 30

@OptIn(ExperimentalCoroutinesApi::class)
class RemindersModel(private val graph: AppGraph) : ViewModel() {
    private val retries = MutableStateFlow(0)

    /** Reminders that were just finished and still play their farewell. The data has already changed. */
    val leaving = mutableStateMapOf<ReminderId, Reminder>()

    /** Counts the times the user emptied the list, for the small celebration. */
    var cleared by mutableIntStateOf(0)
        private set

    val problems = Problems(viewModelScope)

    val state: StateFlow<Load<RemindersUi>> = loadFlow(retries, ::content).flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Load.Loading)

    /** The messages behind reminders without a name. A row that comes near asks for its own with [learn]. */
    val origins = mutableStateMapOf<ReminderId, Origin>()

    /** Read during this visit. The sender may have a new name the next time. */
    private val fresh = ConcurrentHashMap.newKeySet<ReminderId>()

    /** Reads the messages behind reminders without a name, once each. */
    suspend fun learn(list: List<Reminder>) = withContext(Dispatchers.Default) {
        list.forEach { reminder ->
            if (reminder.id !in fresh && reminder.nameless()) attempt { graph.originOf(reminder)?.let { origins[reminder.id] = it; fresh += reminder.id } }
        }
    }

    private class Lists(val now: Long, val agenda: Agenda, val done: Done, val bills: List<Reminder>, val toPay: List<Money>)

    /**
     * Sorts, groups and dates the reminders once for each change of them. What else changes on the page, such as the
     * progress of the first reading, is put beside them without touching them.
     */
    private fun content(): Flow<RemindersUi> {
        fresh.clear()
        val options = graph.settings.settings.map { it.screens.plan }.distinctUntilChanged()
        val lists = combine(graph.reminders.reminders(ReminderFilter.ALL).distinctUntilChanged(), options, graph.clock.days(), ::Triple).transformLatest { (all, plan, day) ->
            val (today, zone) = day
            val (past, coming) = all.map { it.plain(zone) }.partition { it.done }
            val open = coming.shown(plan)
            val done = Done(past.sortedByDescending { it.doneAt ?: it.at ?: 0 }.byMonth(zone))
            val agenda = agenda(open, today, zone).let { (days, undated) -> Agenda(today, days, undated) }
            // The open ones have their names before they are shown, the finished ones right after.
            learn(agenda.rows.take(SCREENFUL).mapNotNull { it.reminder })
            var behind = done.months.asSequence().flatMap { it.second }.take(SCREENFUL).toList()
            // Wakes only when the screen has something new to say.
            while (true) {
                val now = graph.clock.now()
                val bills = billsToPay(open, past, now)
                emit(Lists(now, agenda, done, bills, bills.sums()))
                learn(behind)
                behind = emptyList()
                delay((nextChange(open, now, zone) - now).coerceAtLeast(1_000))
            }
        }
        return combine(lists, graph.settings.settings, graph.categories.categories, graph.system.state, graph.system.index) { all, settings, categories, system, index ->
            RemindersUi(
                all.now, all.agenda.today, all.agenda, all.done, all.bills, all.toPay, settings.money.hideAmounts, settings.screens.plan.dateStrip,
                settings.language.use24Hour, categories, system, index.takeIf { it.phase == IndexPhase.FIRST_READ },
            )
        }.distinctUntilChanged()
    }

    /** A day without a time is said as one. What has seats and no type is a show, also when the index calls it a visit. */
    private fun Reminder.plain(zone: ZoneId): Reminder {
        val day = dayOnly(zone)
        val show = kind == ReminderKind.DOCTOR && (detail as? Detail.Event)?.let { it.type == null && it.seats.isNotEmpty() } == true
        return if (allDay == day && !show) this else copy(allDay = day, kind = if (show) ReminderKind.FILM else kind)
    }

    fun retry() { retries.value++ }

    /** The change happens now; the card says goodbye by itself. Undo is offered by the app's undo bar. */
    fun finish(id: ReminderId) {
        if (id in leaving) return
        val reminder = (state.value as? Load.Ready)?.value?.agenda?.find(id) ?: return
        leaving[id] = reminder
        viewModelScope.launch {
            failure { graph.reminders.setDone(id, true) }?.let {
                leaving.remove(id)
                problems.tell(it)
                return@launch
            }
            // Undo during the farewell: the card turns round and comes back.
            // The end of the farewell ends the look too: a finished reminder does not change any more.
            val undone = combine(graph.reminders.reminder(id), snapshotFlow { id in leaving }) { now, parting -> if (now?.done == false) true else if (parting) null else false }.firstOrNull { it != null }
            if (undone != true) return@launch
            // It lets go only when the list has the card again, so the card does not blink.
            state.first { id !in leaving || (it as? Load.Ready)?.value?.agenda?.find(id) != null }
            leaving.remove(id)
        }
    }

    /** The farewell of a card ended. */
    fun gone(id: ReminderId) {
        if (leaving.remove(id) == null || leaving.isNotEmpty()) return
        if ((state.value as? Load.Ready)?.value?.agenda?.rows?.none { it.reminder?.id != id } == true) cleared++
    }

    fun stopFarewells() = leaving.clear()

    /** A bill whose day passed without a payment: now it is paid. */
    fun settle(id: ReminderId) = act { graph.reminders.setDone(id, true) }
    fun reopen(id: ReminderId) = act { graph.reminders.setDone(id, false) }
    fun remove(it: Reminder) = act { if (it.byApp) graph.ignored.ignore(it.id) else graph.reminders.delete(it.id) }
    val ignores = graph.ignored.ignored.map { it.isNotEmpty() }.catch { emit(false) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    /** The time now. [RemindersUi.now] can be hours old, because the page wakes only when it has something new to say. */
    fun now(): Long = graph.clock.now()
    fun snooze(id: ReminderId, until: Long) = act { graph.reminders.snooze(id, until) }
    fun showAmounts(show: Boolean) = act { graph.settings.update { it.copy(money = it.money.copy(hideAmounts = !show)) } }

    private fun act(block: suspend () -> Unit) = problems.run(block)
}
