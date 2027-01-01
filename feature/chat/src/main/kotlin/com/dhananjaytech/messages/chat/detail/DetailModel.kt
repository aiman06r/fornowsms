package com.dhananjaytech.messages.chat.detail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.Loaded
import com.dhananjaytech.messages.chat.common.addToDraft
import com.dhananjaytech.messages.chat.common.forwarded
import com.dhananjaytech.messages.chat.common.isPayment
import com.dhananjaytech.messages.chat.common.quietly
import com.dhananjaytech.messages.chat.common.words
import com.dhananjaytech.messages.chat.write.SharedFiles
import com.dhananjaytech.messages.chat.write.copyOutboxFiles
import com.dhananjaytech.messages.chat.talk.report
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderAlert
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.settings.OtpAutoDelete
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything one detail page shows, from the message itself and from what the user has corrected. */
internal data class DetailState(val message: Message, val chat: Conversation?, val reminder: Reminder?, val entry: MoneyEntry?, val account: MoneyAccount?,
    val correction: Correction? = null,
    /** The user's own spending category for a bill or a parcel. */
    val spend: String? = null,
    /** The user said that the app read this message wrongly. Then it is only a message. */
    val ignored: Boolean = false,
) {
    /** The facts, with the user's corrections and the state of the reminder on top. */
    val detail: Detail? = facts()

    /** What the Money lock covers. */
    val isPayment: Boolean get() = message.isPayment || detail is Detail.Transaction || detail is Detail.Bill

    /** Without a payment that the user, here or for this sender, called "not a payment". */
    val shown: Detail? get() = detail.takeUnless { ignored || it is Detail.Transaction && (correction?.notMoney == true || (it.status == Detail.Transaction.Status.DONE && entry == null)) }

    private fun facts(): Detail? {
        val read = message.insight?.detail
        val kept = reminder?.detail?.takeIf { read == null || it::class == read::class }
        return when (val base = kept ?: read) {
            is Detail.Transaction -> entry?.let {
                base.copy(amount = it.amount, incoming = it.incoming, counterparty = it.counterparty ?: base.counterparty, at = it.at, spendCategory = it.spendCategory, status = it.status,
                    directionSure = it.directionSure || correction?.incoming != null)
            } ?: base
            is Detail.Bill -> (reminder?.let { base.copy(amount = it.amount ?: base.amount, minimumDue = it.minimumDue ?: base.minimumDue, dueAt = it.at ?: base.dueAt, paid = base.paid || it.settled) } ?: base).let { if (spend == null) it else it.copy(spendCategory = spend) }
            // A parcel that went back is settled too, but nobody received it.
            is Detail.Parcel -> if (reminder?.settled == true && base.stage != Detail.Parcel.Stage.RETURNED) base.copy(stage = Detail.Parcel.Stage.DELIVERED) else base
            else -> base
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
internal class DetailModel(private val graph: AppGraph, val id: MessageId, private val shared: SharedFiles? = null) : ViewModel() {
    /** Null while it is read; a value of null means the message is gone. */
    val state: StateFlow<Loaded<DetailState?>?> = graph.messages.message(id).flatMapLatest { message ->
        if (message == null) return@flatMapLatest flowOf(Loaded(null))
        combine(
            graph.conversations.conversation(message.conversationId), graph.reminders.forMessage(id), graph.money.entry(id), graph.money.accounts,
            combine(graph.money.correction(id), graph.money.spendCategory(id), graph.ignored.isIgnored(id), ::Triple),
        ) { chat, reminder, entry, accounts, (fix, spend, ignored) ->
            // Two banks can have cards with the same last figures, so only a known account opens.
            val account = accounts.firstOrNull { it.owns(entry?.accountId) }
            Loaded(DetailState(message, chat, reminder, entry, account, fix, spend, ignored))
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    var problem by mutableStateOf<Int?>(null)

    /** The user has just said "Not a scam"; the message itself is read again a moment later. */
    var cleared by mutableStateOf(false)
        private set

    private var wasRead = false

    /** The page shows the message. A message behind a lock stays unread, and so does a picture that waits for its download. */
    fun read() {
        val message = now?.message ?: return
        if (wasRead || message.waiting != null) return
        wasRead = true
        if (message.read || message.outgoing) return
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                // Android can refuse without an error: then the message is still unread, and the next look asks again.
                var done = false
                quietly {
                    graph.messages.apply(setOf(id), MessageAction.MARK_READ)
                    done = graph.messages.message(id).first()?.read != false
                }
                wasRead = done
            }
        }
    }

    private val now: DetailState? get() = state.value?.value

    fun apply(action: MessageAction, done: (Boolean) -> Unit = {}) = act(done = done) { graph.messages.apply(setOf(id), action) }
    fun apply(action: ConversationAction, done: (Boolean) -> Unit = {}) = act(done = done) { now?.let { graph.conversations.apply(setOf(it.message.conversationId), action) } }
    fun move(to: CategoryId, always: Boolean) = act {
        if (always) now?.let { graph.conversations.move(setOf(it.message.conversationId), to, always = true) } else graph.conversations.moveMessage(id, to)
    }

    fun notScam() {
        cleared = true
        apply(ConversationAction.NOT_SPAM) { done -> if (!done) cleared = false }
    }

    /** Puts the message in the box of another chat; nothing is sent. */
    fun forward(to: List<String>, group: ConversationId?, open: (ConversationId) -> Unit) = act {
        val message = now?.message ?: return@act
        val chat = group ?: graph.conversations.findOrCreate(to)
        val words = listOf(message).forwarded(graph.settings.settings.value.sending.signature).copyOutboxFiles(shared)
            ?: run { problem = R.string.chat_file_problem; return@act }
        graph.addToDraft(chat, words)
        open(chat)
    }

    fun autoDelete(choice: OtpAutoDelete) = act { graph.settings.update { it.copy(otp = it.otp.copy(autoDelete = choice)) } }

    // ---------- corrections ----------

    fun correct(correction: Correction, remember: Boolean) = act { graph.money.correct(id, correction, remember) }

    fun ignore() = act { graph.ignored.ignore(id) }
    fun bringBack() = act { graph.ignored.bringBack(id) }

    /** A category of a payment is a correction of the payment; a bill or a parcel keeps its own, and its reminder shows the same. */
    fun spendCategory(key: String, remember: Boolean) = act {
        val state = now ?: return@act
        when (val detail = state.detail) {
            is Detail.Transaction -> graph.money.correct(id, Correction(spendCategory = key), remember)
            is Detail.Bill -> {
                graph.money.setSpendCategory(id, key)
                // Only the category: the title, the day and the alerts can be the user's own.
                state.reminder?.let { graph.reminders.save(it.copy(detail = (it.detail as? Detail.Bill ?: detail).copy(spendCategory = key))) }
            }
            else -> graph.money.setSpendCategory(id, key)
        }
    }

    /** Keeps corrected facts of a bill, ticket, event or parcel with its reminder. */
    fun facts(detail: Detail) = act { now?.let { graph.reminders.save(it.asReminder(detail)) } }

    fun done(done: Boolean) = act {
        val state = now ?: return@act
        val reminder = state.reminder?.id ?: graph.reminders.save(state.asReminder(state.detail ?: return@act))
        graph.reminders.setDone(reminder, done)
    }

    /** What the user left alone in the sheet stays as the reminder has it: they can have changed it there. */
    private fun DetailState.asReminder(detail: Detail): Reminder {
        val old = reminder
        val was = this.detail
        fun <T> own(of: (Detail?) -> T, theirs: (Reminder) -> T): T = if (old != null && of(detail) == of(was)) theirs(old) else of(detail)
        val kind = when (detail) {
            is Detail.Bill -> ReminderKind.BILL
            is Detail.Trip -> when (detail.mode) {
                Detail.Trip.Mode.FLIGHT -> ReminderKind.FLIGHT
                Detail.Trip.Mode.BUS -> ReminderKind.BUS
                else -> ReminderKind.TRAIN
            }
            is Detail.Parcel -> ReminderKind.PARCEL
            else -> ReminderKind.EVENT
        }
        val title = own({ it?.heading }) { it.title } ?: old?.title ?: chat?.title ?: message.address
        val at = own({ it?.moment }) { it.at }
        val amount = own({ (it as? Detail.Bill)?.amount }) { it.amount }
        val minimum = own({ (it as? Detail.Bill)?.minimumDue }) { it.minimumDue }
        val day = detail is Detail.Bill
        // A visit or a journey that had only a day has a time now, or the other way round.
        val onlyDay = when (detail) {
            is Detail.Trip -> at == null || detail.dayOnly
            is Detail.Event -> at == null || detail.dayOnly
            else -> null
        }.takeUnless { old != null && at == old.at && detail.hasNoTime == this.detail.hasNoTime }
        return (old ?: Reminder(ReminderId(""), kind, title, at, allDay = day, alerts = listOf(ReminderAlert(if (day) 1 else 0, 9 * 60, automatic = true)), sourceMessageId = message.id))
            .copy(title = title, at = at, allDay = onlyDay ?: old?.allDay ?: day, amount = amount ?: old?.amount, minimumDue = minimum ?: old?.minimumDue, detail = detail)
    }

    private val Detail.heading: String? get() = when (this) {
        is Detail.Bill -> biller
        is Detail.Trip -> listOfNotNull(from, to).joinToString(" → ").takeIf { it.isNotEmpty() } ?: name
        is Detail.Parcel -> item
        is Detail.Event -> title
        else -> null
    }

    private val Detail.moment: Long? get() = when (this) {
        is Detail.Bill -> dueAt
        is Detail.Trip -> departsAt
        is Detail.Parcel -> expectedAt
        is Detail.Event -> at
        else -> null
    }

    private val Detail?.hasNoTime get() = this is Detail.Trip && dayOnly || this is Detail.Event && dayOnly

    // ---------- scam ----------

    /** Sends the report that the user has read and changed. */
    fun report(text: String, sim: SimId, onSent: () -> Unit) = act(R.string.chat_not_sent) {
        graph.report(text, sim)
        onSent()
    }

    private fun act(words: Int = R.string.chat_did_not_work, done: (Boolean) -> Unit = {}, block: suspend () -> Unit) {
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                val worked = try {
                    block()
                    true
                } catch (stopped: CancellationException) {
                    throw stopped
                } catch (failed: Exception) {
                    problem = failed.words(words)
                    false
                }
                done(worked)
            }
        }
    }
}
