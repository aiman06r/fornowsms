package com.dhananjaytech.messages.chat.talk

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.isPayment
import com.dhananjaytech.messages.chat.text.LocalTimeText
import com.dhananjaytech.messages.chat.text.TextLink
import com.dhananjaytech.messages.chat.text.withCoveredAmounts
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessagePart
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.settings.ChatOptions
import com.dhananjaytech.messages.model.settings.CodeGrouping
import java.time.LocalDate
import kotlinx.coroutines.delay

/** What every message on the screen needs to know. It changes only when a setting or the day changes. */
@Immutable
internal data class ChatUi(
    val chat: Conversation,
    /** Money is locked: payments are covered. */
    val moneyClosed: Boolean,
    val sims: List<Sim>,
    val options: ChatOptions,
    /** A moment of today, for "Today" and "Yesterday". */
    val today: Long,
    val scale: Float,
    val scamWarnings: Boolean,
    val hideAmounts: Boolean,
    val grouping: CodeGrouping,
    val labelGround: Boolean,
    /** The colour of the chat's tab. */
    val tint: Color,
    val clock: AppClock,
    val actions: MessageActions,
)

/** "Hide amounts" covers what a company writes, not what people write to each other. */
internal fun ChatUi.hidesAmounts(message: Message): Boolean = hideAmounts && !message.outgoing && chat.kind == ConversationKind.COMPANY

/** What can be done with one message. */
@Stable
internal class MessageActions(
    /** With the place of the bubble on the screen, null when it is not there any more. */
    val hold: (Message, () -> Rect?) -> Unit,
    val open: (MessageId) -> Unit,
    val link: (Message, TextLink) -> Unit,
    val part: (Message, MessagePart) -> Unit,
    val remind: (Message) -> Unit,
    val editReminder: (ReminderId, MessageId) -> Unit,
    val retry: (Message) -> Unit,
    val cancel: (Message) -> Unit,
    val download: (Message) -> Unit,
    val changeTime: (Message) -> Unit,
    val copyCode: (String, MessageId) -> Unit,
    val paid: (ReminderId) -> Unit,
    val unlockMoney: () -> Unit,
    /** The message that is drawn above its menu now. */
    val held: () -> MessageId?,
    /** The chosen messages, or null while nothing is being chosen. */
    val picked: () -> Set<MessageId>?,
    val pick: (Message) -> Unit,
) {
    /** How many lines unfold or fold under a bubble because the user asked for it. The bubbles above go with it at once then. */
    var unfolding by mutableIntStateOf(0)
}

/** The words of a message as the chat shows them. "Hide amounts" also covers the amounts in what a company writes. */
@Composable
internal fun shownText(message: Message, ui: ChatUi, text: String = message.body): String {
    val hides = ui.hidesAmounts(message)
    if (!hides) return text
    val cover = stringResource(R.string.chat_hidden_amount)
    return remember(text, message.insight, cover) { text.withCoveredAmounts(cover, message.insight?.detail) }
}

/** Today's date, checked each minute while the screen is open. Nothing redraws until the day changes. */
@Composable
internal fun rememberToday(clock: AppClock): Long {
    val text = LocalTimeText.current
    fun noon(day: LocalDate) = day.atTime(12, 0).atZone(text.zone).toInstant().toEpochMilli()
    var today by remember(text) { mutableLongStateOf(noon(text.date(clock.now()))) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, text) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                today = noon(text.date(clock.now()))
                delay(60_000)
            }
        }
    }
    return today
}

/** The time, each second until [until], for a code that runs out. After that it stands still. */
@Composable
internal fun rememberSeconds(clock: AppClock, until: Long?): Long {
    var now by remember(clock, until) { mutableLongStateOf(clock.now()) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, clock, until) {
        if (until == null) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            now = clock.now()
            while (now < until) {
                // Wakes on the second, so the figures and the dots change together.
                delay(((until - now) % 1000).let { if (it <= 0) 1000 else it })
                now = clock.now()
            }
        }
    }
    return now
}

/** False until [at], then true. Wakes up for that moment only. */
@Composable
internal fun rememberPassed(clock: AppClock, at: Long): Boolean {
    var passed by remember(clock, at) { mutableStateOf(clock.now() >= at) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, clock, at) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val left = at - clock.now()
                passed = left <= 0
                if (passed) break
                delay(left.coerceAtLeast(1_000))
            }
        }
    }
    return passed
}

/** What a chat offers first: its newest code that still works, and its newest message with a time still to come. */
@Immutable
internal data class FirstChoice(val code: MessageId?, val remind: MessageId?, val until: Long, val scheduled: Boolean, val cameOn: SimId?, val unread: Boolean)

/** Paging keeps the same message instances on append and prepend. Room maps fresh ones on refresh
 * (including jumps). Keep just the two edges so a refresh or replacement starts a new scan. */
internal class LoadedRange {
    private var size = 0
    private var first: Message? = null
    private var last: Message? = null

    fun added(list: List<Message>): IntRange {
        val extra = list.size - size
        val range = when {
            size == 0 || extra <= 0 -> list.indices
            list.first() === first && list[size - 1] === last -> size until list.size
            list.last() === last && list[extra] === first -> 0 until extra
            else -> list.indices
        }
        size = list.size
        first = list.firstOrNull()
        last = list.lastOrNull()
        return range
    }
}

private fun Message.codeEnd() = (insight?.detail as? Detail.Otp)?.endFor(this) ?: 0
private fun Message.remindAt() = insight?.reminderHint?.at ?: 0

internal class Choices(private val scamWarnings: Boolean, private val closed: Boolean = false) {
    private val loaded = LoadedRange()
    private var code: Message? = null
    private var remind: Message? = null
    private var incoming: Message? = null
    private var scheduled = false
    private var unread = false

    fun update(list: List<Message>, now: Long): FirstChoice {
        val added = loaded.added(list)
        val range = if ((code?.codeEnd() ?: Long.MAX_VALUE) <= now || (remind?.remindAt() ?: Long.MAX_VALUE) <= now) list.indices else added
        val prepend = range.first == 0 && range.last < list.lastIndex
        var nextCode = if (range.first == 0) null else code
        var nextRemind = if (range.first == 0) null else remind
        var nextIncoming = if (range.first == 0) null else incoming
        if (range.first == 0 && !prepend) { scheduled = false; unread = false }
        for (i in range) {
            val message = list[i]
            if (!message.outgoing && nextIncoming == null) nextIncoming = message
            if (message.state == DeliveryState.SCHEDULED) scheduled = true
            if (!message.read && !message.outgoing) unread = true
            if (message.outgoing || (closed && message.isPayment) || (scamWarnings && message.insight?.scamReasons?.isNotEmpty() == true)) continue
            if (nextCode == null && message.codeEnd() > now) nextCode = message
            if (nextRemind == null && message.remindAt() > now) nextRemind = message
        }
        if (!prepend || nextCode != null) code = nextCode
        if (!prepend || nextRemind != null) remind = nextRemind
        if (!prepend || nextIncoming != null) incoming = nextIncoming
        val until = minOf(code?.codeEnd() ?: Long.MAX_VALUE, remind?.remindAt() ?: Long.MAX_VALUE)
        return FirstChoice(code?.id, remind?.id, until, scheduled, incoming?.simId, unread)
    }
}

internal fun firstChoice(newestFirst: List<Message>, scamWarnings: Boolean, now: Long): FirstChoice =
    Choices(scamWarnings).update(newestFirst, now)

@Composable
internal fun rememberFirstChoice(newestFirst: List<Message>, scamWarnings: Boolean, clock: AppClock, closed: Boolean = false): FirstChoice {
    val choices = remember(clock, scamWarnings, closed) { Choices(scamWarnings, closed) }
    var now by remember(clock, newestFirst) { mutableLongStateOf(clock.now()) }
    val first = remember(newestFirst, choices, now) { choices.update(newestFirst, now) }
    val over = first.until != Long.MAX_VALUE && rememberPassed(clock, first.until)
    if (over) LaunchedEffect(first) { now = clock.now() }
    return first
}

/**
 * One tap on Send. When it [shows], [message] stands in the chat at once, until the store has the real one. The two belong
 * together by the [id] that sending returns, never by their words.
 */
@Stable
internal class Sent(val message: Message, /** The newest message at the tap. */ val after: MessageId?, val shows: Boolean) {
    val key: String get() = message.id.value
    var id by mutableStateOf<MessageId?>(null)

    /** The real message was in the chat. From then on nothing stands in for it, also when it is deleted. */
    var there by mutableStateOf(false)
}

/** Which message came out of which tap, and the taps that still show their own words, newest first. */
internal class Sends(private val of: Map<MessageId, Sent>, private val seen: Map<MessageId, Sent>, val waiting: List<Sent>) {
    /** Never a tap that still shows its own words: the two would have one key. */
    operator fun get(message: MessageId): Sent? = of[message]?.takeUnless { it in waiting }

    fun settle() = seen.forEach { (id, tap) ->
        if (tap.there) return@forEach
        if (tap.id == null) tap.id = id
        tap.there = true
    }

    companion object { val None = Sends(emptyMap(), emptyMap(), emptyList()) }
}

/** [taps] in their order; [newestFirst] is the new end of the chat. */
internal fun sendsOf(taps: List<Sent>, newestFirst: List<Message>): Sends {
    if (taps.isEmpty()) return Sends.None
    val of = HashMap<MessageId, Sent>()
    taps.forEach { tap -> tap.id?.let { of[it] = tap } }
    // The store can show a message a moment before sending returns its id. They come in the order of the taps.
    for (tap in taps) if (tap.id == null && !tap.there) {
        newestFirst.takeWhile { it.id != tap.after }.lastOrNull { it.outgoing && it.at >= tap.message.at && it.id !in of }?.let { of[it.id] = tap }
    }
    val seen = newestFirst.mapNotNull { message -> of[message.id]?.let { message.id to it } }.toMap()
    return Sends(of, seen, taps.filter { it.shows && !it.there && it !in seen.values }.asReversed())
}
