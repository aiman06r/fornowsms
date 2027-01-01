package com.dhananjaytech.messages.chat.talk

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.ItemSnapshotList
import androidx.paging.compose.LazyPagingItems
import com.dhananjaytech.messages.chat.common.isPayment
import com.dhananjaytech.messages.chat.detail.DetailState
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MoneyFacts
import com.dhananjaytech.messages.model.Reminder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onEach

/** So many messages are asked for together. One step of the list is a page of the chat. */
private const val Step = 50

/** What the store knows about the messages around the screen: their reminders, and what the user or the money book says. Asked once for all of them. */
@Immutable
internal data class Around(val asked: Asked, private val reminders: Map<MessageId, Reminder>, private val money: Map<MessageId, MoneyFacts>) {
    /** The ids to ask for. [closed]: payments are covered and not among them. */
    data class Asked(val reminders: Set<MessageId> = emptySet(), val details: Set<MessageId> = emptySet(), val closed: Boolean = false)

    /** The reminder made from a message, also one that the user set for plain words. */
    fun reminder(message: Message): Reminder? = reminders[message.id]

    /** The facts of a company's message with what the user has corrected or marked as done, as on its detail page. */
    fun detail(message: Message): Detail? {
        val read = message.insight?.detail
        if (message.id !in asked.details) return read
        val facts = money[message.id]
        return DetailState(message, null, reminders[message.id], facts?.entry, null, facts?.correction, facts?.spendCategory, ignored = facts?.correction?.ignored == true).shown
    }

    companion object {
        val None = Around(Asked(), emptyMap(), emptyMap())
    }
}

private val Message.canChange: Boolean get() = !outgoing && insight?.detail.let { it != null && it !is Detail.Otp && it !is Detail.Offer && it !is Detail.Balance }

/** What to ask for when the first message on the screen stands in page [step] of [all]. */
internal fun asked(all: ItemSnapshotList<Message>, step: Int, company: Boolean, moneyClosed: Boolean): Around.Asked {
    val near = (maxOf(0, (step - 1) * Step) until minOf(all.size, (step + 3) * Step)).mapNotNull(all::get).filterNot { moneyClosed && it.isPayment }
    val details = if (company) near.filter { it.canChange }.mapTo(HashSet()) { it.id } else emptySet()
    // The card of a company shows a reminder only with its facts; under the words of a person each one is shown.
    return Around.Asked(if (company) details else near.filterNot { it.outgoing }.mapTo(HashSet()) { it.id }, details, moneyClosed)
}

internal fun AppGraph.around(ids: Around.Asked): Flow<Around> =
    combine(reminders.forMessages(ids.reminders), money.forMessages(ids.details)) { reminders, money -> Around(ids, reminders, money) }

/**
 * Asks again only when the list has moved by a page, so it is there before a message comes to the screen. A payment that
 * is covered is not asked for.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
internal fun rememberAround(graph: AppGraph, model: ChatModel, items: LazyPagingItems<Message>, state: LazyListState, company: Boolean, moneyClosed: Boolean): State<Around> = remember(graph, model, items, state, company, moneyClosed) {
    val step by derivedStateOf { state.firstVisibleItemIndex / Step }
    snapshotFlow { asked(items.itemSnapshotList, step, company, moneyClosed) }.distinctUntilChanged().flatMapLatest(graph::around).onEach { model.around = it }
}.collectAsStateWithLifecycle(model.around.takeIf { it.asked.closed == moneyClosed } ?: Around.None)
